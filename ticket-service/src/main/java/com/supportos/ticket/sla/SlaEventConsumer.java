package com.supportos.ticket.sla;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.Topics;
import com.supportos.ticket.domain.TicketPriority;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/**
 * Starts and stops SLA timers from ticket events. The dedupe row and the Redis change happen
 * before the commit: if Redis fails the transaction rolls back, the record is retried, and
 * after 3 failures it goes to the DLT.
 */
@Component
public class SlaEventConsumer {

    static final String CONSUMER = "sla-timer";
    private static final Set<String> FINISHED = Set.of("RESOLVED", "CLOSED");

    private final ObjectMapper mapper;
    private final ProcessedEvents processed;
    private final SlaTimerStore timers;
    private final SlaProperties props;
    /** Dedupe is per consumer group: two groups each get their own copy of every event. */
    private final String consumerGroup;

    public SlaEventConsumer(ObjectMapper mapper, ProcessedEvents processed, SlaTimerStore timers,
                            SlaProperties props,
                            @Value("${supportos.sla.consumer-group:" + CONSUMER + "}") String consumerGroup) {
        this.mapper = mapper;
        this.processed = processed;
        this.timers = timers;
        this.props = props;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(topics = Topics.TICKET_EVENTS, groupId = "${supportos.sla.consumer-group:" + CONSUMER + "}")
    @Transactional
    public void onEvent(String payload) throws JsonProcessingException {
        TicketEvent event = mapper.readValue(payload, TicketEvent.class);
        if (!processed.markFirstSeen(event.eventId(), consumerGroup)) {
            return;
        }
        switch (event.type()) {
            case TICKET_CREATED -> {
                TicketPriority priority = TicketPriority.valueOf(event.priority());
                for (SlaKind kind : SlaKind.values()) {
                    timers.schedule(kind, event.ticketId(), event.occurredAt().plus(props.target(kind, priority)));
                }
            }
            case AGENT_REPLIED -> timers.cancel(SlaKind.FIRST_RESPONSE, event.ticketId());
            case STATUS_CHANGED -> {
                if (FINISHED.contains(event.status())) {
                    for (SlaKind kind : SlaKind.values()) {
                        timers.cancel(kind, event.ticketId());
                    }
                } else if (FINISHED.contains(event.detail()) && event.priority() != null) {
                    // Reopened (detail holds the previous status): the resolution clock starts again
                    // from the reopen. The first response already happened, so that timer stays off.
                    TicketPriority priority = TicketPriority.valueOf(event.priority());
                    timers.schedule(SlaKind.RESOLUTION, event.ticketId(),
                            event.occurredAt().plus(props.target(SlaKind.RESOLUTION, priority)));
                }
            }
            default -> { }
        }
    }
}
