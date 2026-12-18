package com.supportos.ticket.sla;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SlaBreachRepository extends JpaRepository<SlaBreach, Long> {

    List<SlaBreach> findByTicketIdOrderByBreachedAt(UUID ticketId);

    /** Returns 0 when this breach was already recorded. */
    @Modifying
    @Query(value = """
            INSERT INTO sla_breaches (ticket_id, kind, due_at, breached_at)
            VALUES (:ticketId, :kind, :dueAt, :breachedAt)
            ON CONFLICT ON CONSTRAINT uq_sla_breaches_ticket_kind DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(UUID ticketId, String kind, Instant dueAt, Instant breachedAt);
}
