CREATE TABLE tickets (
    id                 UUID PRIMARY KEY,
    customer_id        UUID         NOT NULL,
    subject            VARCHAR(200) NOT NULL,
    status             VARCHAR(30)  NOT NULL,
    priority           VARCHAR(10)  NOT NULL,
    category           VARCHAR(50),
    assigned_agent_id  UUID,
    created_at         TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    first_response_at  TIMESTAMPTZ,
    resolved_at        TIMESTAMPTZ,
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_tickets_status CHECK (status IN
        ('OPEN', 'AI_HANDLING', 'WAITING_ON_AGENT', 'WAITING_ON_CUSTOMER', 'RESOLVED', 'CLOSED')),
    CONSTRAINT ck_tickets_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT'))
);

-- Customer "my tickets" list and the agent queue filtered by status, newest first.
CREATE INDEX idx_tickets_customer_created ON tickets (customer_id, created_at DESC);
CREATE INDEX idx_tickets_status_created ON tickets (status, created_at DESC);
CREATE INDEX idx_tickets_assignee ON tickets (assigned_agent_id) WHERE assigned_agent_id IS NOT NULL;

-- Append-only history of status changes. Feeds SLA and analytics later.
CREATE TABLE ticket_status_history (
    id          BIGSERIAL PRIMARY KEY,
    ticket_id   UUID        NOT NULL REFERENCES tickets (id) ON DELETE CASCADE,
    from_status VARCHAR(30),
    to_status   VARCHAR(30) NOT NULL,
    changed_by  UUID,
    changed_at  TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_status_history_ticket ON ticket_status_history (ticket_id, changed_at);
