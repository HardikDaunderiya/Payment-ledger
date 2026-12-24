package com.hardik.payledger.config;

import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaListenerStarterTest {

    private final KafkaListenerEndpointRegistry registry = mock(KafkaListenerEndpointRegistry.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final KafkaListenerStarter starter = new KafkaListenerStarter(registry);

    KafkaListenerStarterTest() {
        when(registry.getListenerContainers()).thenReturn(List.of(container));
        when(container.getListenerId()).thenReturn("settlement");
    }

    @Test
    void startsTheListenersWhenTheAppIsReady() {
        starter.onReady();

        verify(container).start();
    }

    @Test
    void aFailedStartIsResetAndRetriedInsteadOfFailingTheApp() {
        doThrow(new KafkaException("Failed to construct kafka consumer"))
                .doNothing()
                .when(container).start();

        assertThat(starter.startListeners()).isFalse();
        verify(container).stop();

        assertThat(starter.startListeners()).isTrue();
        verify(container, times(2)).start();
    }

    @Test
    void stopsRetryingOnceEveryListenerHasStarted() {
        starter.onReady();
        starter.retry();
        starter.retry();

        verify(container, times(1)).start();
    }

    @Test
    void leavesRunningListenersAlone() {
        when(container.isRunning()).thenReturn(true);

        starter.onReady();

        verify(container, never()).start();
    }

    @Test
    void doesNotRestartListenersWhileTheAppShutsDown() {
        doThrow(new KafkaException("Failed to construct kafka consumer")).when(container).start();
        starter.onReady();

        starter.onClose();
        starter.retry();

        verify(container, times(1)).start();
    }
}
