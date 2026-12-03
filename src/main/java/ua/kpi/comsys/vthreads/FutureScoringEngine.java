package ua.kpi.comsys.vthreads;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;

/** Parallel blocking calls collected in completion order for fail-fast cleanup. */
abstract class FutureScoringEngine implements FinancialScoringEngine {
    private final List<RiskAgency> agencies;
    private final ManagedExecutor executor;

    FutureScoringEngine(List<RiskAgency> agencies, ExecutorService executor) {
        this.agencies = ScoringSupport.validateAgencies(agencies);
        this.executor = new ManagedExecutor(executor);
    }

    @Override
    public final ScoringVerdict evaluateRequest(CreditRequest request) {
        ScoringSupport.validateRequest(request);
        long started = System.nanoTime();
        BlockingQueue<Future<RiskScore>> completed = new LinkedBlockingQueue<>();
        List<Future<RiskScore>> futures = new ArrayList<>(3);
        try {
            for (RiskAgency agency : agencies) {
                futures.add(executor.submit(() -> ScoringSupport.assess(agency, request), completed));
            }
            List<RiskScore> scores = new ArrayList<>(3);
            for (int i = 0; i < 3; i++) {
                scores.add(completed.take().get());
            }
            return ScoringSupport.aggregate(request, scores, started);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ScoringException("risk assessment interrupted", ex);
        } catch (ExecutionException | CancellationException ex) {
            throw ScoringSupport.failure(ex);
        } finally {
            futures.forEach(future -> future.cancel(true));
        }
    }

    @Override
    public final void close() {
        executor.close();
    }
}
