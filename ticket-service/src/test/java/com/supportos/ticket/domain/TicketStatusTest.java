package com.supportos.ticket.domain;

import com.supportos.common.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TicketStatusTest {

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void closedCannotMoveAnywhere(TicketStatus next) {
        assertThat(TicketStatus.CLOSED.canTransitionTo(next)).isFalse();
    }

    @Test
    void resolvedTicketCanBeReopened() {
        Ticket ticket = new Ticket(UUID.randomUUID(), "Refund", TicketPriority.HIGH);
        Instant now = Instant.parse("2026-12-17T10:00:00Z");

        ticket.changeStatus(TicketStatus.WAITING_ON_AGENT, now);
        ticket.changeStatus(TicketStatus.RESOLVED, now);
        assertThat(ticket.getResolvedAt()).isEqualTo(now);

        ticket.changeStatus(TicketStatus.WAITING_ON_AGENT, now.plusSeconds(60));
        assertThat(ticket.getResolvedAt()).isNull();
    }

    @Test
    void invalidJumpIsRejected() {
        Ticket ticket = new Ticket(UUID.randomUUID(), "Refund", TicketPriority.HIGH);
        Instant now = Instant.now();
        ticket.changeStatus(TicketStatus.CLOSED, now);

        assertThatThrownBy(() -> ticket.changeStatus(TicketStatus.OPEN, now))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("CLOSED");
    }

    @Test
    void firstResponseIsRecordedOnce() {
        Ticket ticket = new Ticket(UUID.randomUUID(), "Login issue", TicketPriority.LOW);
        Instant first = Instant.parse("2026-12-17T10:00:00Z");

        ticket.recordStaffReply(first);
        ticket.recordStaffReply(first.plusSeconds(300));

        assertThat(ticket.getFirstResponseAt()).isEqualTo(first);
    }
}
