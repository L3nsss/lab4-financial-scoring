package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;

/** A validated loan application. Monetary values are expressed in UAH. */
public record CreditRequest(String taxId, BigDecimal requestedAmount, int termMonths) {
    public CreditRequest {
        if (taxId == null || !taxId.matches("[0-9]{10}")) {
            throw new IllegalArgumentException("taxId must contain exactly 10 ASCII digits");
        }
        if (requestedAmount == null
                || requestedAmount.compareTo(new BigDecimal("1000.00")) < 0
                || requestedAmount.compareTo(new BigDecimal("1000000.00")) > 0) {
            throw new IllegalArgumentException("requestedAmount must be between 1000 and 1000000 UAH");
        }
        if (termMonths < 1 || termMonths > 120) {
            throw new IllegalArgumentException("termMonths must be between 1 and 120");
        }
    }
}
