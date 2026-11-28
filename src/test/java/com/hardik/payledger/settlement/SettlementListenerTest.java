package com.hardik.payledger.settlement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.TransactionStatus;
import com.hardik.payledger.transaction.TransactionType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class SettlementListenerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SettlementService settlement = mock(SettlementService.class);
    private final SettlementListener listener = new SettlementListener(settlement, mapper);

    @Test
    void captureEventIsParsedAndSettled() throws Exception {
        TransactionEvent event = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
                TransactionType.CAPTURE, TransactionStatus.CAPTURED, 2_500, "INR", 1_700_000_000L);

        listener.onMessage(mapper.writeValueAsString(event));

        ArgumentCaptor<TransactionEvent> settled = ArgumentCaptor.forClass(TransactionEvent.class);
        verify(settlement).settle(settled.capture());
        assertThat(settled.getValue()).isEqualTo(event);
    }

    @Test
    void transactionIdIsInTheLogContextWhileSettlingAndClearedAfter() throws Exception {
        TransactionEvent event = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
                TransactionType.CAPTURE, TransactionStatus.CAPTURED, 2_500, "INR", 0);
        String[] seen = new String[1];
        doAnswer(inv -> seen[0] = MDC.get("transactionId")).when(settlement).settle(event);

        listener.onMessage(mapper.writeValueAsString(event));

        assertThat(seen[0]).isEqualTo(event.transactionId().toString());
        assertThat(MDC.get("transactionId")).isNull();
    }

    @Test
    void otherEventTypesAreIgnored() throws Exception {
        TransactionEvent refund = new TransactionEvent(UUID.randomUUID(), UUID.randomUUID(),
                TransactionType.REFUND, TransactionStatus.REFUNDED, 2_500, "INR", 0);

        listener.onMessage(mapper.writeValueAsString(refund));

        verifyNoInteractions(settlement);
    }

    @Test
    void unparseableMessageIsMalformed() {
        assertThatThrownBy(() -> listener.onMessage("{not json")).isInstanceOf(MalformedEventException.class);
        verifyNoInteractions(settlement);
    }

    @Test
    void messageWithoutATransactionIdIsMalformed() {
        assertThatThrownBy(() -> listener.onMessage("{\"type\":\"CAPTURE\"}")).isInstanceOf(MalformedEventException.class);
        verifyNoInteractions(settlement);
    }
}
