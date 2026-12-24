package com.hardik.payledger.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Starts the Kafka listeners once the app is up, and keeps trying while Kafka can't be reached.
 *
 * <p>Left to Spring, the listeners start during startup, and a consumer can't even be created
 * when the bootstrap host doesn't resolve (as when Aiven powers off its free Kafka): startup
 * fails and the whole API is down. Started here instead ({@code spring.kafka.listener.auto-startup}
 * is false), the API serves requests without Kafka; captured payments wait in the outbox and
 * settle once the listeners are running.
 *
 * <p>This only covers starting. Once a listener runs, its consumer reconnects by itself if Kafka
 * goes away later, so the retries stop when every listener has started, or when the app shuts down.
 */
@Component
public class KafkaListenerStarter {

    private static final Logger log = LoggerFactory.getLogger(KafkaListenerStarter.class);

    private final KafkaListenerEndpointRegistry registry;
    private volatile boolean done;

    public KafkaListenerStarter(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        startListeners();
    }

    @Scheduled(initialDelayString = "${payledger.kafka.listener-start-retry-ms}",
               fixedDelayString = "${payledger.kafka.listener-start-retry-ms}")
    void retry() {
        if (!done) {
            startListeners();
        }
    }

    @EventListener(ContextClosedEvent.class)
    void onClose() {
        done = true;
    }

    /** Starts every listener that isn't running; true when all of them run. */
    synchronized boolean startListeners() {
        if (done) {
            return true;
        }
        boolean allRunning = true;
        for (MessageListenerContainer container : registry.getListenerContainers()) {
            if (container.isRunning()) {
                continue;
            }
            try {
                container.start();
                log.info("Kafka listener {} started", container.getListenerId());
            } catch (RuntimeException e) {
                allRunning = false;
                // A failed start can leave the container marked as running with no consumer,
                // and then the next start() does nothing. Stopping it resets that.
                container.stop();
                Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
                log.warn("Kafka listener {} not started, retrying: {}: {}", container.getListenerId(),
                        cause.getClass().getSimpleName(), cause.getMessage());
            }
        }
        done = allRunning;
        return allRunning;
    }
}
