package com.supportos.tools.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tool_audit_log")
public class AuditLogEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_role")
    private String actorRole;

    @Column(nullable = false)
    private String action;

    @Column(nullable = false)
    private String target;

    private String arguments;

    @Column(nullable = false)
    private String outcome;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "correlation_id")
    private String correlationId;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    protected AuditLogEntry() {
    }

    public AuditLogEntry(Instant occurredAt, UUID actorId, String actorRole, String action, String target,
                         String arguments, String outcome, String errorCode, long durationMs,
                         String correlationId, String idempotencyKey) {
        this.occurredAt = occurredAt;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.action = action;
        this.target = target;
        this.arguments = arguments;
        this.outcome = outcome;
        this.errorCode = errorCode;
        this.durationMs = durationMs;
        this.correlationId = correlationId;
        this.idempotencyKey = idempotencyKey;
    }

    public Long getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public UUID getActorId() { return actorId; }
    public String getActorRole() { return actorRole; }
    public String getAction() { return action; }
    public String getTarget() { return target; }
    public String getArguments() { return arguments; }
    public String getOutcome() { return outcome; }
    public String getErrorCode() { return errorCode; }
    public long getDurationMs() { return durationMs; }
    public String getCorrelationId() { return correlationId; }
    public String getIdempotencyKey() { return idempotencyKey; }
}
