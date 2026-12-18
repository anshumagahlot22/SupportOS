package com.supportos.common.events;

public enum TicketEventType {
    TICKET_CREATED,
    STATUS_CHANGED,
    MESSAGE_POSTED,
    /** First and later replies from an agent; the SLA timer only cares about the first. */
    AGENT_REPLIED,
    SLA_BREACHED
}
