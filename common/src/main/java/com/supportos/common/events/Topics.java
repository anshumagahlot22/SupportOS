package com.supportos.common.events;

public final class Topics {

    /** All ticket lifecycle events. Partition key: ticketId. */
    public static final String TICKET_EVENTS = "ticket.events";

    /** Records that failed after retries. Same partition count so the partition can be kept. */
    public static final String TICKET_EVENTS_DLT = "ticket.events.DLT";

    private Topics() {
    }
}
