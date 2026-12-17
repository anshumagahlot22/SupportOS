package com.supportos.ticket.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TicketStatusChangeRepository extends JpaRepository<TicketStatusChange, Long> {

    List<TicketStatusChange> findByTicketIdOrderByChangedAtAsc(UUID ticketId);
}
