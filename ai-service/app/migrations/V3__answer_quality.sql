-- Every knowledge-base answer, kept for the knowledge-gap report and the analytics dashboard.
CREATE TABLE answer_log (
    id            BIGSERIAL PRIMARY KEY,
    question      VARCHAR(2000) NOT NULL,
    mode          VARCHAR(20)   NOT NULL,  -- generated | extractive | none | cache
    confidence    NUMERIC(4, 2) NOT NULL,
    needs_human   BOOLEAN       NOT NULL,
    top_section   VARCHAR(300),
    latency_ms    INTEGER       NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_answer_log_gaps ON answer_log (created_at) WHERE needs_human;

-- Thumbs up or down from a customer on an AI chat message. One vote per person per message.
CREATE TABLE answer_feedback (
    message_id      VARCHAR(100)  NOT NULL,
    user_id         UUID          NOT NULL,
    conversation_id VARCHAR(100)  NOT NULL,
    question        VARCHAR(2000) NOT NULL,
    answer          VARCHAR(4000) NOT NULL,
    helpful         BOOLEAN       NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (message_id, user_id)
);
CREATE INDEX idx_answer_feedback_created ON answer_feedback (created_at);
