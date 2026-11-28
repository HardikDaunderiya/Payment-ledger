package com.hardik.payledger.settlement;

import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StubIssuerClientTest {

    private static final TransactionEvent EVENT = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
            TransactionType.CAPTURE, TransactionStatus.CAPTURED, 1_000, "INR", 0);

    @Test
    void zeroFailureRateAlwaysSettles() {
        StubIssuerClient issuer = new StubIssuerClient(0, 0.0, () -> 0.0);

        assertThatCode(() -> issuer.settle(EVENT)).doesNotThrowAnyException();
    }

    @Test
    void fullFailureRateAlwaysFails() {
        StubIssuerClient issuer = new StubIssuerClient(0, 1.0, () -> 0.999);

        assertThatThrownBy(() -> issuer.settle(EVENT)).isInstanceOf(IssuerUnavailableException.class);
    }

    @Test
    void failsWhenTheRandomDrawFallsUnderTheFailureRate() {
        assertThatThrownBy(() -> new StubIssuerClient(0, 0.3, () -> 0.29).settle(EVENT))
                .isInstanceOf(IssuerUnavailableException.class);
        assertThatCode(() -> new StubIssuerClient(0, 0.3, () -> 0.30).settle(EVENT))
                .doesNotThrowAnyException();
    }

    @Test
    void canBeReconfiguredAtRuntime() {
        StubIssuerClient issuer = new StubIssuerClient(0, 0.0, () -> 0.5);

        issuer.configure(0, 1.0);

        assertThatThrownBy(() -> issuer.settle(EVENT)).isInstanceOf(IssuerUnavailableException.class);
    }

    @Test
    void rejectsAFailureRateOutsideZeroToOne() {
        StubIssuerClient issuer = new StubIssuerClient(0, 0.0, () -> 0.5);

        assertThatThrownBy(() -> issuer.configure(0, 1.5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.configure(-1, 0.5)).isInstanceOf(IllegalArgumentException.class);
    }
}
