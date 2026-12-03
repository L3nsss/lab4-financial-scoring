package ua.kpi.comsys.vthreads;

/** A scoring service whose executors must be closed after use. */
public interface FinancialScoringEngine extends AutoCloseable {
    ScoringVerdict evaluateRequest(CreditRequest request);

    @Override
    void close();
}
