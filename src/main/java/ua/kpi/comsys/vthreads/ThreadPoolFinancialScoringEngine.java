package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Classic blocking I/O on a fixed number of platform worker threads. */
public final class ThreadPoolFinancialScoringEngine extends FutureScoringEngine {
    public ThreadPoolFinancialScoringEngine(int poolSize) {
        this(MockRiskAgency.defaultAgencies(), poolSize);
    }

    public ThreadPoolFinancialScoringEngine(List<RiskAgency> agencies, int poolSize) {
        super(ScoringSupport.validateAgencies(agencies), createExecutor(poolSize));
    }

    static ThreadPoolExecutor createExecutor(int poolSize) {
        if (poolSize < 1) {
            throw new IllegalArgumentException("poolSize must be positive");
        }
        return new ThreadPoolExecutor(poolSize, poolSize, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), Thread.ofPlatform().name("scoring-pool-", 0).factory());
    }
}
