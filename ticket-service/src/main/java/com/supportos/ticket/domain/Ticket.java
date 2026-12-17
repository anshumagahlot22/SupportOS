package com.supportos.ticket.domain;

import com.supportos.common.web.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tickets")
public class Ticket {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(nullable = false)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TicketStatus status = TicketStatus.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TicketPriority priority;

    private String category;

    @Column(name = "assigned_agent_id")
    private UUID assignedAgentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "first_response_at")
    private Instant firstResponseAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Version
    private Long version;

    protected Ticket() {
    }

    public Ticket(UUID customerId, String subject, TicketPriority priority) {
        this.customerId = customerId;
        this.subject = subject;
        this.priority = priority;
    }

    /** Applies a status change, enforcing the state machine. Returns the previous status. */
    public TicketStatus changeStatus(TicketStatus next, Instant now) {
        if (status == next) {
            return status;
        }
        if (!status.canTransitionTo(next)) {
            throw ApiException.conflict("INVALID_TRANSITION",
                    "Cannot move ticket from " + status + " to " + next);
        }
        TicketStatus previous = status;
        status = next;
        if (next == TicketStatus.RESOLVED) {
            resolvedAt = now;
        } else if (previous == TicketStatus.RESOLVED && next != TicketStatus.CLOSED) {
            resolvedAt = null; // reopened
        }
        return previous;
    }

    public void assignTo(UUID agentId) {
        if (status.isTerminal()) {
            throw ApiException.conflict("TICKET_CLOSED", "Closed tickets cannot be reassigned");
        }
        this.assignedAgentId = agentId;
    }

    public void recordStaffReply(Instant now) {
        if (firstResponseAt == null) {
            firstResponseAt = now;
        }
    }

    public boolean isOwnedBy(UUID userId) {
        return customerId.equals(userId);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public String getSubject() { return subject; }
    public TicketStatus getStatus() { return status; }
    public TicketPriority getPriority() { return priority; }
    public String getCategory() { return category; }
    public UUID getAssignedAgentId() { return assignedAgentId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getFirstResponseAt() { return firstResponseAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public Long getVersion() { return version; }
}
