-- Who did what through the tools API, including failed and replayed calls.
-- Written in its own transaction so failures are kept even when the action rolls back.
CREATE TABLE tool_audit_log (
    id               BIGSERIAL PRIMARY KEY,
    occurred_at      TIMESTAMPTZ  NOT NULL,
    actor_id         UUID,
    actor_role       VARCHAR(20),
    action           VARCHAR(50)  NOT NULL,
    target           VARCHAR(200) NOT NULL,
    arguments        TEXT,
    outcome          VARCHAR(20)  NOT NULL,
    error_code       VARCHAR(50),
    duration_ms      BIGINT       NOT NULL,
    correlation_id   VARCHAR(100),
    idempotency_key  VARCHAR(100),
    CONSTRAINT ck_audit_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE', 'REPLAYED'))
);

CREATE INDEX idx_audit_occurred ON tool_audit_log (occurred_at DESC);
CREATE INDEX idx_audit_actor ON tool_audit_log (actor_id, occurred_at DESC);
