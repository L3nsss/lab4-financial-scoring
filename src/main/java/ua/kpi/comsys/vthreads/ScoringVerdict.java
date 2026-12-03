package ua.kpi.comsys.vthreads;

/** The aggregated decision and the elapsed service time, including queueing. */
public record ScoringVerdict(
        String traceId,
        CreditRequest request,
        int finalScore,
        boolean approved,
        long processingTimeMs) { }
