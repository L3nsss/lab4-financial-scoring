package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class FinancialScoringEngineTest {
    private static final CreditRequest REQUEST =
            new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);

    enum EngineKind {
        THREAD_POOL, COMPLETABLE_FUTURE, VIRTUAL_THREADS;

        FinancialScoringEngine create(List<RiskAgency> agencies) {
            return switch (this) {
                case THREAD_POOL -> new ThreadPoolFinancialScoringEngine(agencies, 3);
                case COMPLETABLE_FUTURE -> new CompletableFutureFinancialScoringEngine(agencies, 3);
                case VIRTUAL_THREADS -> new VirtualThreadFinancialScoringEngine(agencies);
            };
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void computesAverageAndApprovesExactlyAtThreshold(EngineKind kind) {
        try (FinancialScoringEngine engine = kind.create(scores(800, 650, 500))) {
            ScoringVerdict verdict = engine.evaluateRequest(REQUEST);
            assertEquals(650, verdict.finalScore());
            assertTrue(verdict.approved());
            assertSame(REQUEST, verdict.request());
            assertTrue(verdict.processingTimeMs() >= 0);
            assertTrue(verdict.traceId().startsWith("TRACE-FIN-"));
            UUID.fromString(verdict.traceId().substring("TRACE-FIN-".length()));
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void rejectsScoreImmediatelyBelowThreshold(EngineKind kind) {
        try (FinancialScoringEngine engine = kind.create(scores(649, 650, 650))) {
            ScoringVerdict verdict = engine.evaluateRequest(REQUEST);
            assertEquals(649, verdict.finalScore());
            assertFalse(verdict.approved());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void truncatesFractionalAverageAsRequiredByIntegerFormula(EngineKind kind) {
        try (FinancialScoringEngine engine = kind.create(scores(650, 651, 651))) {
            assertEquals(650, engine.evaluateRequest(REQUEST).finalScore());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void anyBlacklistedAgencyOverridesHighScores(EngineKind kind) {
        for (int blacklistedIndex = 0; blacklistedIndex < 3; blacklistedIndex++) {
            int index = blacklistedIndex;
            List<RiskAgency> agencies = List.of(
                    request -> new RiskScore("A", 850, index == 0),
                    request -> new RiskScore("B", 850, index == 1),
                    request -> new RiskScore("C", 850, index == 2));
            try (FinancialScoringEngine engine = kind.create(agencies)) {
                ScoringVerdict verdict = engine.evaluateRequest(REQUEST);
                assertEquals(0, verdict.finalScore());
                assertFalse(verdict.approved());
            }
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void createsIndependentTraceIdsForRepeatedRequests(EngineKind kind) {
        try (FinancialScoringEngine engine = kind.create(scores(700, 700, 700))) {
            assertNotEquals(engine.evaluateRequest(REQUEST).traceId(),
                    engine.evaluateRequest(REQUEST).traceId());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void rejectsNullRequestBeforeContactingAnyAgency(EngineKind kind) {
        AtomicInteger calls = new AtomicInteger();
        RiskAgency agency = request -> {
            calls.incrementAndGet();
            return new RiskScore("A", 700, false);
        };
        try (FinancialScoringEngine engine = kind.create(List.of(agency, agency, agency))) {
            assertThrows(IllegalArgumentException.class, () -> engine.evaluateRequest(null));
            assertEquals(0, calls.get());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void startsAllThreeAgencyCallsBeforeWaitingForTheirResults(EngineKind kind) {
        CountDownLatch started = new CountDownLatch(3);
        AtomicInteger calls = new AtomicInteger();
        RiskAgency agency = request -> {
            calls.incrementAndGet();
            started.countDown();
            if (!started.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The agency calls were not concurrent");
            }
            return new RiskScore("A", 700, false);
        };
        try (FinancialScoringEngine engine = kind.create(List.of(agency, agency, agency))) {
            assertEquals(700, engine.evaluateRequest(REQUEST).finalScore());
            assertEquals(3, calls.get());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void usesCorrectThreadTypeForBlockingAgencyCalls(EngineKind kind) {
        AtomicInteger observed = new AtomicInteger();
        RiskAgency agency = request -> {
            assertEquals(kind == EngineKind.VIRTUAL_THREADS, Thread.currentThread().isVirtual());
            observed.incrementAndGet();
            return new RiskScore("A", 700, false);
        };
        try (FinancialScoringEngine engine = kind.create(List.of(agency, agency, agency))) {
            engine.evaluateRequest(REQUEST);
            assertEquals(3, observed.get());
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void providerFailureCannotProduceAnApprovedVerdict(EngineKind kind) {
        IllegalStateException providerError = new IllegalStateException("Provider I/O failed");
        RiskAgency failing = request -> {
            throw providerError;
        };
        try (FinancialScoringEngine engine = kind.create(List.of(
                constant("A", 850), failing, constant("C", 850)))) {
            ScoringException error = assertThrows(ScoringException.class,
                    () -> engine.evaluateRequest(REQUEST));
            Throwable cause = error;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertSame(providerError, cause);
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void missingProviderResultCannotProduceAnApprovedVerdict(EngineKind kind) {
        try (FinancialScoringEngine engine = kind.create(List.of(
                constant("A", 850), request -> null, constant("C", 850)))) {
            assertThrows(ScoringException.class, () -> engine.evaluateRequest(REQUEST));
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void rejectsInvalidAgencyScoreBeforeProducingVerdict(EngineKind kind) {
        for (RiskScore invalid : List.of(new RiskScore("A", 299, false),
                new RiskScore("A", 851, false), new RiskScore(" ", 700, false),
                new RiskScore(null, 700, false))) {
            try (FinancialScoringEngine engine = kind.create(List.of(
                    request -> invalid, constant("B", 700), constant("C", 700)))) {
                assertThrows(ScoringException.class, () -> engine.evaluateRequest(REQUEST));
            }
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void failureCancelsOtherInFlightAgencyCalls(EngineKind kind) throws Exception {
        CountDownLatch otherAgenciesStarted = new CountDownLatch(2);
        CountDownLatch interrupted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        RiskAgency failing = request -> {
            if (!otherAgenciesStarted.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Other agency calls did not start");
            }
            throw new IllegalStateException("Agency I/O failed");
        };
        RiskAgency blocking = request -> {
            otherAgenciesStarted.countDown();
            try {
                release.await();
                return new RiskScore("A", 700, false);
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
        };
        try (FinancialScoringEngine engine = kind.create(List.of(blocking, failing, blocking))) {
            try {
                assertThrows(ScoringException.class, () -> engine.evaluateRequest(REQUEST));
                assertTrue(interrupted.await(2, TimeUnit.SECONDS),
                        "A failed request must cancel its remaining I/O tasks");
            } finally {
                release.countDown();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void interruptionRestoresCallerFlagAndCancelsAllAgencyCalls(EngineKind kind) throws Exception {
        CountDownLatch started = new CountDownLatch(3);
        CountDownLatch interrupted = new CountDownLatch(3);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch callerFinished = new CountDownLatch(1);
        AtomicBoolean callerFlag = new AtomicBoolean();
        AtomicReference<Throwable> callerError = new AtomicReference<>();
        RiskAgency blocking = request -> {
            started.countDown();
            try {
                release.await();
                return new RiskScore("A", 700, false);
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
        };
        try (FinancialScoringEngine engine = kind.create(List.of(blocking, blocking, blocking))) {
            Thread caller = Thread.ofVirtual().unstarted(() -> {
                try {
                    engine.evaluateRequest(REQUEST);
                } catch (Throwable error) {
                    callerError.set(error);
                    callerFlag.set(Thread.currentThread().isInterrupted());
                } finally {
                    callerFinished.countDown();
                }
            });
            try {
                caller.start();
                assertTrue(started.await(2, TimeUnit.SECONDS));
                caller.interrupt();
                assertTrue(callerFinished.await(2, TimeUnit.SECONDS));
                assertTrue(callerError.get() instanceof ScoringException);
                assertTrue(callerFlag.get(), "The interrupted status must be preserved");
                assertTrue(interrupted.await(2, TimeUnit.SECONDS));
            } finally {
                release.countDown();
                caller.interrupt();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(EngineKind.class)
    void closingEngineRejectsFurtherWorkAndIsIdempotent(EngineKind kind) {
        FinancialScoringEngine engine = kind.create(scores(700, 700, 700));
        engine.close();
        engine.close();
        assertThrows(IllegalStateException.class, () -> engine.evaluateRequest(REQUEST));
    }

    @Test
    void completableFutureApiReturnsBeforeAgenciesFinish() throws Exception {
        CountDownLatch started = new CountDownLatch(3);
        CountDownLatch release = new CountDownLatch(1);
        RiskAgency agency = request -> {
            started.countDown();
            release.await();
            return new RiskScore("A", 700, false);
        };
        try (CompletableFutureFinancialScoringEngine engine =
                     new CompletableFutureFinancialScoringEngine(List.of(agency, agency, agency), 3);
             ExecutorService driver = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                Future<CompletableFuture<ScoringVerdict>> submitted =
                        driver.submit(() -> engine.evaluateAsync(REQUEST));
                CompletableFuture<ScoringVerdict> result = submitted.get(2, TimeUnit.SECONDS);
                assertTrue(started.await(2, TimeUnit.SECONDS));
                assertFalse(result.isDone());
                release.countDown();
                assertEquals(700, result.get(2, TimeUnit.SECONDS).finalScore());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void threadPoolEnforcesConfiguredWorkerLimitAcrossConcurrentRequests() throws Exception {
        CountDownLatch twoWorkersStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        RiskAgency agency = request -> {
            int current = active.incrementAndGet();
            maximum.accumulateAndGet(current, Math::max);
            twoWorkersStarted.countDown();
            try {
                release.await();
                return new RiskScore("A", 700, false);
            } finally {
                active.decrementAndGet();
            }
        };
        try (ThreadPoolFinancialScoringEngine engine =
                     new ThreadPoolFinancialScoringEngine(List.of(agency, agency, agency), 2);
             ExecutorService driver = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                List<Future<ScoringVerdict>> results = List.of(
                        driver.submit(() -> engine.evaluateRequest(REQUEST)),
                        driver.submit(() -> engine.evaluateRequest(REQUEST)),
                        driver.submit(() -> engine.evaluateRequest(REQUEST)),
                        driver.submit(() -> engine.evaluateRequest(REQUEST)));
                assertTrue(twoWorkersStarted.await(2, TimeUnit.SECONDS));
                assertEquals(2, active.get());
                release.countDown();
                for (Future<ScoringVerdict> result : results) {
                    assertEquals(700, result.get(2, TimeUnit.SECONDS).finalScore());
                }
                assertEquals(2, maximum.get());
            } finally {
                release.countDown();
            }
        }
    }

    private static List<RiskAgency> scores(int first, int second, int third) {
        return List.of(constant("A", first), constant("B", second), constant("C", third));
    }

    private static RiskAgency constant(String name, int score) {
        return request -> new RiskScore(name, score, false);
    }
}
