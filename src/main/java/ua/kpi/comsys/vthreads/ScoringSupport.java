package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Common validation and business rules; concurrency remains in each engine. */
final class ScoringSupport {
    private ScoringSupport() { }

    static CreditRequest validateRequest(CreditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        return request;
    }

    static List<RiskAgency> validateAgencies(List<RiskAgency> agencies) {
        if (agencies == null || agencies.size() != 3 || agencies.stream().anyMatch(a -> a == null)) {
            throw new IllegalArgumentException("exactly three non-null risk agencies are required");
        }
        return List.copyOf(agencies);
    }

    static RiskScore assess(RiskAgency agency, CreditRequest request) throws InterruptedException {
        RiskScore score = agency.assess(request);
        if (score == null || score.agencyName() == null || score.agencyName().isBlank()
                || score.score() < 300 || score.score() > 850) {
            throw new ScoringException("risk agency returned an invalid response");
        }
        return score;
    }

    static ScoringVerdict aggregate(CreditRequest request, List<RiskScore> scores, long startedNanos) {
        boolean blacklisted = scores.stream().anyMatch(RiskScore::isBlacklisted);
        int finalScore = blacklisted ? 0 : scores.stream().mapToInt(RiskScore::score).sum() / 3;
        return new ScoringVerdict(
                "TRACE-FIN-" + UUID.randomUUID(), request, finalScore,
                !blacklisted && finalScore >= 650,
                (System.nanoTime() - startedNanos) / 1_000_000);
    }

    static ScoringException failure(Throwable error) {
        while ((error instanceof ExecutionException || error instanceof CompletionException)
                && error.getCause() != null) {
            error = error.getCause();
        }
        return error instanceof ScoringException scoring
                ? scoring : new ScoringException("risk assessment failed", error);
    }
}
