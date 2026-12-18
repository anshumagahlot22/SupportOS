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
import org.springframework.util.backoff.FixedBackOff;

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
     * Retries a failing record 3 times, 1 second apart, then parks it on the DLT (same
     * partition) and moves on, so one poison message cannot block its partition forever.
     * Boot wires this into every @KafkaListener container.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(Topics.TICKET_EVENTS_DLT, record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3));
        handler.addNotRetryableExceptions(com.fasterxml.jackson.core.JsonProcessingException.class);
        return handler;
    }
}
