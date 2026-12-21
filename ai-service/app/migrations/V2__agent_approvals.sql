-- Refunds the agent wants to make but a human must approve first.
CREATE TABLE agent_approvals (
    id              UUID PRIMARY KEY,  -- derived from conversation + message + order + amount, so a re-run can't duplicate it
    conversation_id VARCHAR(100)  NOT NULL,
    customer_id     UUID          NOT NULL,
    order_number    VARCHAR(20)   NOT NULL,
    amount          NUMERIC(12, 2) NOT NULL,
    reason          VARCHAR(50)   NOT NULL,
    status          VARCHAR(20)   NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXECUTED', 'FAILED')),
    requested_at    TIMESTAMPTZ   NOT NULL,
    decided_by      UUID,
    decided_at      TIMESTAMPTZ,
    note            VARCHAR(500),
    refund_id       VARCHAR(64)
);

CREATE INDEX idx_agent_approvals_pending ON agent_approvals (requested_at) WHERE status = 'PENDING';
