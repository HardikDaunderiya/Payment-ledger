package com.hardik.payledger.settlement;

import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.common.PayLedgerException;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionRecord;
import com.hardik.payledger.transaction.TransactionRepository;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SettlementServiceTest {

    private final Map<UUID, TransactionRecord> transactions = new HashMap<>();
    private final IssuerGateway issuer = mock(IssuerGateway.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private SettlementService service;

    @BeforeEach
    void setUp() {
        TransactionRepository repository = mock(TransactionRepository.class);
        when(repository.findById(any())).thenAnswer(inv -> Optional.ofNullable(transactions.get(inv.<UUID>getArgument(0))));
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        service = new SettlementService(repository, issuer, new OptimisticRetry(txManager, 3, 0), txManager, meters);
    }

    @Test
    void capturedPaymentIsSettled() {
        TransactionRecord payment = payment(TransactionStatus.CAPTURED);
        when(issuer.settle(any())).thenReturn(SettlementOutcome.SETTLED);

        service.settle(eventFor(payment));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.SETTLED);
        assertThat(count("settled")).isEqualTo(1);
    }

    @Test
    void openBreakerParksThePaymentInPendingSettlement() {
        TransactionRecord payment = payment(TransactionStatus.CAPTURED);
        when(issuer.settle(any())).thenReturn(SettlementOutcome.DEFERRED);

        service.settle(eventFor(payment));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.PENDING_SETTLEMENT);
        assertThat(count("deferred")).isEqualTo(1);
    }

    @Test
    void pendingPaymentSettlesOnALaterDelivery() {
        TransactionRecord payment = payment(TransactionStatus.PENDING_SETTLEMENT);
        when(issuer.settle(any())).thenReturn(SettlementOutcome.SETTLED);

        service.settle(eventFor(payment));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.SETTLED);
    }

    @Test
    void pendingPaymentDeferredAgainJustStaysPending() {
        TransactionRecord payment = payment(TransactionStatus.PENDING_SETTLEMENT);
        when(issuer.settle(any())).thenReturn(SettlementOutcome.DEFERRED);

        service.settle(eventFor(payment));

        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.PENDING_SETTLEMENT);
    }

    @Test
    void duplicateDeliveryOfASettledPaymentIsSkippedWithoutCallingTheIssuer() {
        TransactionRecord payment = payment(TransactionStatus.SETTLED);

        service.settle(eventFor(payment));

        verifyNoInteractions(issuer);
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.SETTLED);
        assertThat(count("skipped")).isEqualTo(1);
    }

    @Test
    void paymentRefundedBeforeSettlementIsSkipped() {
        TransactionRecord payment = payment(TransactionStatus.REFUNDED);

        service.settle(eventFor(payment));

        verifyNoInteractions(issuer);
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.REFUNDED);
    }

    @Test
    void issuerFailureIsRethrownForKafkaToRedeliverAndLeavesTheStatusAlone() {
        TransactionRecord payment = payment(TransactionStatus.CAPTURED);
        when(issuer.settle(any())).thenThrow(new IssuerUnavailableException("down"));

        assertThatThrownBy(() -> service.settle(eventFor(payment))).isInstanceOf(IssuerUnavailableException.class);
        assertThat(payment.getStatus()).isEqualTo(TransactionStatus.CAPTURED);
        assertThat(count("failed")).isEqualTo(1);
    }

    @Test
    void eventForAnUnknownPaymentIsTransactionNotFound() {
        TransactionEvent event = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
                TransactionType.CAPTURE, TransactionStatus.CAPTURED, 1_000, "INR", 0);

        assertThatThrownBy(() -> service.settle(event))
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode()).isEqualTo(ErrorCode.TRANSACTION_NOT_FOUND));
        verifyNoInteractions(issuer);
    }

    private TransactionRecord payment(TransactionStatus status) {
        TransactionRecord payment = TransactionRecord.create(TransactionType.AUTHORIZE, status,
                UUID.randomUUID(), UUID.randomUUID(), 1_000, "INR", null, "k");
        transactions.put(payment.getId(), payment);
        return payment;
    }

    private static TransactionEvent eventFor(TransactionRecord payment) {
        return TransactionEvent.captured(payment, payment.getAmountMinor());
    }

    private double count(String result) {
        var counter = meters.find("payledger.settlement").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }
}
