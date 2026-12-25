package com.supportos.ticket.config;

import com.supportos.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;

import java.time.Duration;

@Configuration
public class KafkaConfig {

    /** Partitions cap consumer parallelism per group; ticketId keying keeps per-ticket order. */
    @Bean
    NewTopic ticketEventsTopic(@Value("${supportos.kafka.partitions:6}") int partitions) {
        return TopicBuilder.name(Topics.TICKET_EVENTS).partitions(partitions).replicas(1).build();
    }

    @Bean
    NewTopic ticketEventsDltTopic(@Value("${supportos.kafka.partitions:6}") int partitions) {
        return TopicBuilder.name(Topics.TICKET_EVENTS_DLT).partitions(partitions).replicas(1).build();
    }

    /**
     * A failing record is retried 3 times, 1 second apart, then parked on the DLT (same
     * partition), so one poison message cannot block its partition forever.
     *
     * <p>Infrastructure being down is different: the record is fine, and parking it would lose
     * it (the DLT is not replayed). Connection failures to Redis or the database keep retrying
     * with exponential backoff, up to {@code supportos.kafka.retry.max-elapsed}, so a short outage
     * delays SLA timers instead of dropping them. Each wait stays under the max poll interval.
     * Boot wires this into every @KafkaListener container.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template,
                                          @Value("${supportos.kafka.retry.initial-interval:1s}") Duration initial,
                                          @Value("${supportos.kafka.retry.max-interval:30s}") Duration maxInterval,
                                          @Value("${supportos.kafka.retry.max-elapsed:15m}") Duration maxElapsed) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(Topics.TICKET_EVENTS_DLT, record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3));
        handler.addNotRetryableExceptions(com.fasterxml.jackson.core.JsonProcessingException.class);
        handler.setBackOffFunction((record, ex) -> {
            if (isOutage(ex)) {
                var backOff = new ExponentialBackOff(initial.toMillis(), 2.0);
                backOff.setMaxInterval(maxInterval.toMillis());
                backOff.setMaxElapsedTime(maxElapsed.toMillis());
                return backOff;
            }
            return null; // the default above
        });
        return handler;
    }

    static boolean isOutage(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof RedisConnectionFailureException || t instanceof DataAccessResourceFailureException
                    || t instanceof CannotCreateTransactionException) {
                return true;
            }
        }
        return false;
    }
}
