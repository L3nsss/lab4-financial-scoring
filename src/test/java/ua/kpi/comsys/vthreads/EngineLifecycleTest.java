package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class EngineLifecycleTest {
    private static final CreditRequest REQUEST =
            new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);

    enum Kind {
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
    @EnumSource(Kind.class)
    void closingDuringRequestInterruptsAllAgenciesAndUnblocksCaller(Kind kind) throws Exception {
        CountDownLatch started = new CountDownLatch(3);
        CountDownLatch interrupted = new CountDownLatch(3);
        RiskAgency blocked = blockingAgency(started, interrupted);
        try (var caller = Executors.newVirtualThreadPerTaskExecutor();
             FinancialScoringEngine engine = kind.create(List.of(blocked, blocked, blocked))) {
            var pending = caller.submit(() -> engine.evaluateRequest(REQUEST));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            engine.close();
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> pending.get(2, TimeUnit.SECONDS));
            assertInstanceOf(ScoringException.class, failure.getCause());
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void cancellingAsyncResultInterruptsUnderlyingAgencyTasks() throws Exception {
        CountDownLatch started = new CountDownLatch(3);
        CountDownLatch interrupted = new CountDownLatch(3);
        RiskAgency blocked = blockingAgency(started, interrupted);
        try (var engine = new CompletableFutureFinancialScoringEngine(
                List.of(blocked, blocked, blocked), 3)) {
            CompletableFuture<ScoringVerdict> result = engine.evaluateAsync(REQUEST);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertTrue(result.cancel(true));
            assertTrue(result.isCancelled());
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void closingAsyncEngineCompletesRequestsWhoseTasksAreStillQueued() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        RiskAgency blocked = blockingAgency(started, interrupted);
        try (var engine = new CompletableFutureFinancialScoringEngine(
                List.of(blocked, blocked, blocked), 1)) {
            var first = engine.evaluateAsync(REQUEST);
            var second = engine.evaluateAsync(REQUEST);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            engine.close();
            for (var result : List.of(first, second)) {
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> result.get(2, TimeUnit.SECONDS));
                assertInstanceOf(ScoringException.class, failure.getCause());
            }
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        }
    }

    private static RiskAgency blockingAgency(CountDownLatch started, CountDownLatch interrupted) {
        return request -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
                throw new AssertionError("unreachable");
            } catch (InterruptedException ex) {
                interrupted.countDown();
                throw ex;
            }
        };
    }
}
