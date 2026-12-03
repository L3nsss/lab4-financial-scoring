package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.SplittableRandom;

/**
 * Simulates blocking network I/O. A stable seed gives all engines the same
 * workload: 300–700 ms, scores 300–850 and a 5% blacklist probability per agency.
 */
public final class MockRiskAgency implements RiskAgency {
    private final String agencyName;

    public MockRiskAgency(String agencyName) {
        if (agencyName == null || agencyName.isBlank()) {
            throw new IllegalArgumentException("agencyName must not be blank");
        }
        this.agencyName = agencyName;
    }

    public static List<RiskAgency> defaultAgencies() {
        return List.of(
                new MockRiskAgency("Bureau CreditHistory"),
                new MockRiskAgency("BankInternalScoring"),
                new MockRiskAgency("BlacklistRegistry"));
    }

    @Override
    public RiskScore assess(CreditRequest request) throws InterruptedException {
        ScoringSupport.validateRequest(request);
        long seed = 31L * request.taxId().hashCode() + agencyName.hashCode();
        SplittableRandom random = new SplittableRandom(seed);
        int delayMs = random.nextInt(300, 701);
        int score = random.nextInt(300, 851);
        boolean blacklisted = random.nextInt(100) < 5;
        Thread.sleep(delayMs);
        return new RiskScore(agencyName, score, blacklisted);
    }
}
