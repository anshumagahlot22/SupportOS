package com.supportos.ticket.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Ticket lifecycle as a small state machine. Every change goes through
 * {@link #canTransitionTo(TicketStatus)} so invalid jumps (for example CLOSED back to OPEN) are rejected.
 */
public enum TicketStatus {
    OPEN,
    AI_HANDLING,
    WAITING_ON_AGENT,
    WAITING_ON_CUSTOMER,
    RESOLVED,
    CLOSED;

    public Set<TicketStatus> allowedNext() {
        return switch (this) {
            case OPEN -> EnumSet.of(AI_HANDLING, WAITING_ON_AGENT, RESOLVED, CLOSED);
            case AI_HANDLING -> EnumSet.of(WAITING_ON_AGENT, WAITING_ON_CUSTOMER, RESOLVED);
            case WAITING_ON_AGENT -> EnumSet.of(WAITING_ON_CUSTOMER, RESOLVED);
            case WAITING_ON_CUSTOMER -> EnumSet.of(WAITING_ON_AGENT, AI_HANDLING, RESOLVED, CLOSED);
            case RESOLVED -> EnumSet.of(CLOSED, WAITING_ON_AGENT);
            case CLOSED -> EnumSet.noneOf(TicketStatus.class);
        };
    }

    public boolean canTransitionTo(TicketStatus next) {
        return allowedNext().contains(next);
    }

    public boolean isTerminal() {
        return this == CLOSED;
    }
}
