package com.supportos.ticket.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.Topics;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Records an event in the caller's transaction. Fails if there is no transaction. */
@Component
public class OutboxWriter {

    private final OutboxRepository outbox;
    private final ObjectMapper mapper;

    public OutboxWriter(OutboxRepository outbox, ObjectMapper mapper) {
        this.outbox = outbox;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(TicketEvent event) {
        try {
            outbox.save(new OutboxEvent(event.eventId(), event.ticketId(), event.type().name(),
                    Topics.TICKET_EVENTS, mapper.writeValueAsString(event), event.occurredAt()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise " + event.type(), e);
        }
    }
}
