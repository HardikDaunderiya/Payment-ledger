package com.hardik.payledger.ledger;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegTest {

    private final UUID accountA = UUID.randomUUID();
    private final UUID accountB = UUID.randomUUID();

    @Test
    void debitSignedAmountIsNegative() {
        Leg debit = Leg.debit(accountA, 5_000);
        assertThat(debit.signedAmount()).isEqualTo(-5_000L);
    }

    @Test
    void creditSignedAmountIsPositive() {
        Leg credit = Leg.credit(accountA, 5_000);
        assertThat(credit.signedAmount()).isEqualTo(5_000L);
    }

    @Test
    void balancedLegsSumToZero() {
        List<Leg> legs = List.of(
                Leg.debit(accountA, 5_000),
                Leg.credit(accountB, 5_000)
        );

        long sum = legs.stream().mapToLong(Leg::signedAmount).sum();

        assertThat(sum).isZero();
    }

    @Test
    void unbalancedLegsDoNotSumToZero() {
        List<Leg> legs = List.of(
                Leg.debit(accountA, 5_000),
                Leg.credit(accountB, 4_000)
        );

        long sum = legs.stream().mapToLong(Leg::signedAmount).sum();

        assertThat(sum).isNotZero();
    }

    @Test
    void zeroAmountIsRejected() {
        assertThatThrownBy(() -> Leg.debit(accountA, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void negativeAmountIsRejected() {
        assertThatThrownBy(() -> Leg.credit(accountA, -100))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
