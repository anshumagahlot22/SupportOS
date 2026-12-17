CREATE TABLE conversations (
    id         UUID PRIMARY KEY,
    ticket_id  UUID        NOT NULL REFERENCES tickets (id) ON DELETE CASCADE,
    status     VARCHAR(10) NOT NULL CHECK (status IN ('ACTIVE', 'ENDED')),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at   TIMESTAMPTZ
);

CREATE INDEX idx_conversations_ticket ON conversations (ticket_id, started_at);

CREATE TABLE messages (
    id              UUID PRIMARY KEY,
    conversation_id UUID          NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    sender_type     VARCHAR(10)   NOT NULL CHECK (sender_type IN ('CUSTOMER', 'AGENT', 'AI', 'SYSTEM')),
    sender_id       UUID,
    content         VARCHAR(4000) NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL
);

-- Chat history is always read in time order within one conversation.
CREATE INDEX idx_messages_conversation_created ON messages (conversation_id, created_at);
