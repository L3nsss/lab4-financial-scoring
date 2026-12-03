package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.Executors;

/** One virtual thread per agency call, with interruptible blocking I/O. */
public final class VirtualThreadFinancialScoringEngine extends FutureScoringEngine {
    public VirtualThreadFinancialScoringEngine() {
        this(MockRiskAgency.defaultAgencies());
    }

    public VirtualThreadFinancialScoringEngine(List<RiskAgency> agencies) {
        super(ScoringSupport.validateAgencies(agencies), Executors.newVirtualThreadPerTaskExecutor());
    }
}
