package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(5)
class MockRiskAgencyTest {
    private static final CreditRequest REQUEST =
            new CreditRequest("1234567890", new BigDecimal("50000.00"), 24);

    @Test
    void repeatedInputProducesIdenticalValidResponse() throws InterruptedException {
        MockRiskAgency agency = new MockRiskAgency("Bureau CreditHistory");
        RiskScore first = agency.assess(REQUEST);
        RiskScore second = agency.assess(REQUEST);
        assertEquals(first, second);
        assertEquals("Bureau CreditHistory", first.agencyName());
        assertTrue(first.score() >= 300 && first.score() <= 850);
    }

    @Test
    void defaultAgenciesMatchAllThreeRequiredNames() throws Exception {
        List<RiskAgency> agencies = MockRiskAgency.defaultAgencies();
        assertEquals(3, agencies.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<RiskScore>> futures = agencies.stream()
                    .map(agency -> executor.submit(() -> agency.assess(REQUEST)))
                    .toList();
            Set<String> names = futures.stream().map(future -> {
                try {
                    return future.get().agencyName();
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            }).collect(Collectors.toSet());
            assertEquals(Set.of("Bureau CreditHistory", "BankInternalScoring", "BlacklistRegistry"), names);
        }
    }

    @Test
    void rejectsInvalidMockConfigurationAndNullRequest() {
        assertThrows(IllegalArgumentException.class, () -> new MockRiskAgency(null));
        assertThrows(IllegalArgumentException.class, () -> new MockRiskAgency("  "));
        assertThrows(IllegalArgumentException.class,
                () -> new MockRiskAgency("Bureau").assess(null));
    }

    @Test
    void rejectsInvalidAgencyListsAndPoolSizesBeforeCreatingWorkers() {
        RiskAgency valid = request -> new RiskScore("Test", 650, false);
        List<List<RiskAgency>> invalidLists = Arrays.asList(
                null, List.of(), List.of(valid), Arrays.asList(valid, null, valid));
        for (List<RiskAgency> invalid : invalidLists) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ThreadPoolFinancialScoringEngine(invalid, 3));
            assertThrows(IllegalArgumentException.class,
                    () -> new CompletableFutureFinancialScoringEngine(invalid, 3));
            assertThrows(IllegalArgumentException.class,
                    () -> new VirtualThreadFinancialScoringEngine(invalid));
        }
        for (int poolSize : List.of(0, -1)) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ThreadPoolFinancialScoringEngine(poolSize));
            assertThrows(IllegalArgumentException.class,
                    () -> new CompletableFutureFinancialScoringEngine(poolSize));
        }
    }
}
