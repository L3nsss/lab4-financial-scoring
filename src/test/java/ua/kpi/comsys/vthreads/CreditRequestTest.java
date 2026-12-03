package ua.kpi.comsys.vthreads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class CreditRequestTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "123456789", "12345678901", "12345A7890",
            " 123456789", "123456789 ", "１２３４５６７８９０", "١٢٣٤٥٦٧٨٩٠"})
    void rejectsTaxIdsOtherThanExactlyTenAsciiDigits(String taxId) {
        assertThrows(IllegalArgumentException.class,
                () -> new CreditRequest(taxId, new BigDecimal("1000.00"), 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1000", "0", "999.99", "1000000.01"})
    void rejectsAmountsOutsideInclusiveRange(String amount) {
        assertThrows(IllegalArgumentException.class,
                () -> new CreditRequest("1234567890", new BigDecimal(amount), 1));
    }

    @Test
    void rejectsMissingAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> new CreditRequest("1234567890", null, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 121, Integer.MAX_VALUE})
    void rejectsTermOutsideInclusiveRange(int term) {
        assertThrows(IllegalArgumentException.class,
                () -> new CreditRequest("1234567890", new BigDecimal("1000.00"), term));
    }

    @Test
    void acceptsAmountAndTermBoundariesAndPreservesLeadingTaxIdZeros() {
        CreditRequest lower = new CreditRequest("0000000001", new BigDecimal("1000.00"), 1);
        CreditRequest upper = new CreditRequest("9999999999", new BigDecimal("1000000.00"), 120);

        assertEquals("0000000001", lower.taxId());
        assertEquals(new BigDecimal("1000.00"), lower.requestedAmount());
        assertEquals(1, lower.termMonths());
        assertEquals(new BigDecimal("1000000.00"), upper.requestedAmount());
        assertEquals(120, upper.termMonths());
    }

    @Test
    void comparesMonetaryBoundsNumericallyRegardlessOfScale() {
        assertEquals(new BigDecimal("1E+3"),
                new CreditRequest("1234567890", new BigDecimal("1E+3"), 1).requestedAmount());
        assertEquals(new BigDecimal("1000000.0000"),
                new CreditRequest("1234567890", new BigDecimal("1000000.0000"), 1)
                        .requestedAmount());
    }
}
