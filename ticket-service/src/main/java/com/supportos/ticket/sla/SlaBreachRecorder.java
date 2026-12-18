package com.supportos.ticket.sla;

import com.supportos.common.events.TicketEvent;
import com.supportos.common.events.TicketEventType;
import com.supportos.ticket.domain.Ticket;
import com.supportos.ticket.domain.TicketRepository;
import com.supportos.ticket.domain.TicketStatus;
import com.supportos.ticket.outbox.OutboxWriter;
import com.supportos.ticket.sla.SlaTimerStore.DueTimer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Component
public class SlaBreachRecorder {

    private final TicketRepository tickets;
    private final SlaBreachRepository breaches;
    private final OutboxWriter outbox;

    public SlaBreachRecorder(TicketRepository tickets, SlaBreachRepository breaches, OutboxWriter outbox) {
        this.tickets = tickets;
        this.breaches = breaches;
        this.outbox = outbox;
    }

    /**
     * Re-checks the ticket in the database before recording, because the cancel event may
     * still be on its way through Kafka when the timer comes due.
     */
    @Transactional
    public boolean record(DueTimer timer, Instant now) {
        Ticket ticket = tickets.findById(timer.ticketId()).orElse(null);
        if (ticket == null || !stillApplies(timer.kind(), ticket)) {
            return false;
        }
        if (breaches.insertIfAbsent(ticket.getId(), timer.kind().name(), timer.dueAt(), now) == 0) {
            return false;
        }
        outbox.append(TicketEvent.of(TicketEventType.SLA_BREACHED, ticket.getId(), now)
                .customer(ticket.getCustomerId())
                .status(ticket.getStatus().name())
                .priority(ticket.getPriority().name())
                .detail(timer.kind().name())
                .build());
        return true;
    }

    private static boolean stillApplies(SlaKind kind, Ticket ticket) {
        if (ticket.getStatus() == TicketStatus.RESOLVED || ticket.getStatus() == TicketStatus.CLOSED) {
            return false;
        }
        return kind != SlaKind.FIRST_RESPONSE || ticket.getFirstResponseAt() == null;
    }
}
