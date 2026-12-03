package ua.kpi.comsys.vthreads;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/** Asynchronous composition; the injected I/O itself remains blocking. */
public final class CompletableFutureFinancialScoringEngine implements FinancialScoringEngine {
    private final List<RiskAgency> agencies;
    private final ManagedExecutor executor;
    private final Set<CompletableFuture<ScoringVerdict>> active = ConcurrentHashMap.newKeySet();
    private boolean closed;

    public CompletableFutureFinancialScoringEngine(int poolSize) {
        this(MockRiskAgency.defaultAgencies(), poolSize);
    }

    public CompletableFutureFinancialScoringEngine(List<RiskAgency> agencies, int poolSize) {
        this.agencies = ScoringSupport.validateAgencies(agencies);
        executor = new ManagedExecutor(ThreadPoolFinancialScoringEngine.createExecutor(poolSize));
    }

    /** Returns before any agency finishes; errors also cancel underlying I/O tasks. */
    public synchronized CompletableFuture<ScoringVerdict> evaluateAsync(CreditRequest request) {
        ScoringSupport.validateRequest(request);
        if (closed) {
            throw new IllegalStateException("scoring engine is closed");
        }
        long started = System.nanoTime();
        List<Future<?>> tasks = new ArrayList<>(3);
        List<CompletableFuture<RiskScore>> sources = new ArrayList<>(3);
        CompletableFuture<ScoringVerdict> result = new CompletableFuture<>();
        active.add(result);
        try {
            for (RiskAgency agency : agencies) {
                sources.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return ScoringSupport.assess(agency, request);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new ScoringException("risk agency interrupted", ex);
                    }
                }, command -> tasks.add(executor.submit(() -> {
                    command.run();
                    return null;
                }))));
            }
        } catch (RuntimeException ex) {
            tasks.forEach(task -> task.cancel(true));
            sources.forEach(source -> source.cancel(true));
            active.remove(result);
            throw ex;
        }
        result.whenComplete((verdict, error) -> {
            active.remove(result);
            if (error != null) {
                tasks.forEach(task -> task.cancel(true));
                sources.forEach(source -> source.cancel(true));
            }
        });
        // allOf normally waits for every supplier on error; the callbacks below
        // complete the public result immediately and interrupt sibling tasks.
        for (CompletableFuture<RiskScore> source : sources) {
            source.whenComplete((score, error) -> {
                if (error != null) {
                    result.completeExceptionally(ScoringSupport.failure(error));
                }
            });
        }
        CompletableFuture.allOf(sources.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> ScoringSupport.aggregate(request,
                        sources.stream().map(CompletableFuture::join).toList(), started))
                .whenComplete((verdict, error) -> {
                    if (error == null) {
                        result.complete(verdict);
                    } else {
                        result.completeExceptionally(ScoringSupport.failure(error));
                    }
                });
        return result;
    }

    @Override
    public ScoringVerdict evaluateRequest(CreditRequest request) {
        CompletableFuture<ScoringVerdict> result = evaluateAsync(request);
        try {
            return result.get();
        } catch (InterruptedException ex) {
            result.cancel(true);
            Thread.currentThread().interrupt();
            throw new ScoringException("risk assessment interrupted", ex);
        } catch (ExecutionException | CancellationException ex) {
            throw ScoringSupport.failure(ex);
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            active.forEach(result -> result.completeExceptionally(
                    new ScoringException("scoring engine closed during assessment")));
        }
        executor.close();
    }
}
