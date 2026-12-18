package com.supportos.ticket.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Polls the outbox and publishes to Kafka, keyed by ticket id. Delivery is at-least-once:
 * if the app dies after the send but before the commit, the row is sent again, which is why
 * every event carries an eventId that consumers deduplicate on.
 */
@Component
@ConditionalOnProperty(name = "supportos.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 100;

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock = Clock.systemUTC();

    public OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka) {
        this.outbox = outbox;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${supportos.outbox.poll-interval:500ms}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> batch = outbox.lockNextBatch(BATCH_SIZE);
        for (OutboxEvent event : batch) {
            try {
                kafka.send(event.getTopic(), event.getAggregateId().toString(), event.getPayload())
                        .get(10, TimeUnit.SECONDS);
                event.markPublished(clock.instant());
            } catch (Exception e) {
                // Stop at the first failure so events of one ticket keep their order.
                event.recordFailedAttempt();
                log.warn("Outbox publish failed for event {} ({}), will retry: {}",
                        event.getId(), event.getEventType(), e.getMessage());
                break;
            }
        }
    }
}
