package com.supportos.common.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Event published to {@link Topics#TICKET_EVENTS}, keyed by ticketId so every event of one
 * ticket lands on the same partition and is consumed in order.
 *
 * <p>Flat on purpose: consumers in Java and Python read the same JSON, and optional fields
 * stay null when they do not apply to the event type.
 *
 * @param eventId    unique per event; consumers use it to drop duplicates (at-least-once delivery)
 * @param status     ticket status after the event
 * @param detail     type-specific extra, e.g. the SLA kind for SLA_BREACHED
 */
public record TicketEvent(
        UUID eventId,
        TicketEventType type,
        UUID ticketId,
        UUID customerId,
        UUID actorId,
        String status,
        String priority,
        UUID conversationId,
        UUID messageId,
        String detail,
        Instant occurredAt) {

    public static Builder of(TicketEventType type, UUID ticketId, Instant occurredAt) {
        return new Builder(type, ticketId, occurredAt);
    }

    public static final class Builder {
        private final TicketEventType type;
        private final UUID ticketId;
        private final Instant occurredAt;
        private UUID customerId;
        private UUID actorId;
        private String status;
        private String priority;
        private UUID conversationId;
        private UUID messageId;
        private String detail;

        private Builder(TicketEventType type, UUID ticketId, Instant occurredAt) {
            this.type = type;
            this.ticketId = ticketId;
            this.occurredAt = occurredAt;
        }

        public Builder customer(UUID v) { customerId = v; return this; }
        public Builder actor(UUID v) { actorId = v; return this; }
        public Builder status(String v) { status = v; return this; }
        public Builder priority(String v) { priority = v; return this; }
        public Builder conversation(UUID v) { conversationId = v; return this; }
        public Builder message(UUID v) { messageId = v; return this; }
        public Builder detail(String v) { detail = v; return this; }

        public TicketEvent build() {
            return new TicketEvent(UUID.randomUUID(), type, ticketId, customerId, actorId, status, priority,
                    conversationId, messageId, detail, occurredAt);
        }
    }
}
