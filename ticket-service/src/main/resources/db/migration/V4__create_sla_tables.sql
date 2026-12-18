-- Kafka delivers at least once, so each consumer records the events it has handled
-- and skips repeats (idempotent consumer).
CREATE TABLE processed_events (
    event_id      UUID        NOT NULL,
    consumer      VARCHAR(50) NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (event_id, consumer)
);

CREATE TABLE sla_breaches (
    id           BIGSERIAL PRIMARY KEY,
    ticket_id    UUID        NOT NULL REFERENCES tickets (id) ON DELETE CASCADE,
    kind         VARCHAR(20) NOT NULL,
    due_at       TIMESTAMPTZ NOT NULL,
    breached_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_sla_breaches_kind CHECK (kind IN ('FIRST_RESPONSE', 'RESOLUTION')),
    -- One breach per kind per ticket, even if two scanners race.
    CONSTRAINT uq_sla_breaches_ticket_kind UNIQUE (ticket_id, kind)
);
