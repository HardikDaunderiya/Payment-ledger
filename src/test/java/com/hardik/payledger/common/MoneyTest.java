package com.hardik.payledger.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void positiveAmountIsAccepted() {
        assertThatCode(() -> Money.requirePositive(1, "amountMinor")).doesNotThrowAnyException();
    }

    @Test
    void zeroAmountIsRejected() {
        assertThatThrownBy(() -> Money.requirePositive(0, "amountMinor"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amountMinor");
    }

    @Test
    void negativeAmountIsRejected() {
        assertThatThrownBy(() -> Money.requirePositive(-500, "amountMinor"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sameCurrencyIsAccepted() {
        assertThatCode(() -> Money.requireSameCurrency("INR", "INR")).doesNotThrowAnyException();
    }

    @Test
    void differentCurrencyIsACurrencyMismatch() {
        assertThatThrownBy(() -> Money.requireSameCurrency("INR", "USD"))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode()).isEqualTo(ErrorCode.CURRENCY_MISMATCH));
    }
}
