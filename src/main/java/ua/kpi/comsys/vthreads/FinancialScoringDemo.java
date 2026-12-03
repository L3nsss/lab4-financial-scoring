package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;

/** Small interactive example; the full load test is PerformanceBenchmarkMain. */
public final class FinancialScoringDemo {
    private FinancialScoringDemo() { }

    public static void main(String[] args) {
        CreditRequest request = new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);
        demonstrate("ThreadPool", new ThreadPoolFinancialScoringEngine(10), request);
        demonstrate("CompletableFuture", new CompletableFutureFinancialScoringEngine(10), request);
        demonstrate("VirtualThreads", new VirtualThreadFinancialScoringEngine(), request);
    }

    private static void demonstrate(String label, FinancialScoringEngine engine, CreditRequest request) {
        try (engine) {
            ScoringVerdict verdict = engine.evaluateRequest(request);
            System.out.printf("%s: score=%d, approved=%s, time=%d ms, trace=%s%n",
                    label, verdict.finalScore(), verdict.approved(),
                    verdict.processingTimeMs(), verdict.traceId());
        }
    }
}
