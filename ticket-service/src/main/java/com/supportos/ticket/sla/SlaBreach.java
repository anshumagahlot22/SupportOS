package com.supportos.ticket.sla;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sla_breaches")
public class SlaBreach {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private SlaKind kind;

    @Column(name = "due_at", nullable = false, updatable = false)
    private Instant dueAt;

    @Column(name = "breached_at", nullable = false, updatable = false)
    private Instant breachedAt;

    protected SlaBreach() {
    }

    public UUID getTicketId() { return ticketId; }
    public SlaKind getKind() { return kind; }
    public Instant getDueAt() { return dueAt; }
    public Instant getBreachedAt() { return breachedAt; }
}
