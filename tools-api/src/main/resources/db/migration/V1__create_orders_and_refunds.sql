-- Money is stored in paise (BIGINT), never as floating point.
CREATE TABLE orders (
    id              UUID PRIMARY KEY,
    order_number    VARCHAR(20)  NOT NULL UNIQUE,
    customer_id     UUID         NOT NULL,
    item_summary    VARCHAR(200) NOT NULL,
    amount_paise    BIGINT       NOT NULL CHECK (amount_paise > 0),
    currency        VARCHAR(3)   NOT NULL DEFAULT 'INR',
    status          VARCHAR(20)  NOT NULL,
    placed_at       TIMESTAMPTZ  NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_orders_status CHECK (status IN
        ('PLACED', 'SHIPPED', 'DELIVERED', 'CANCELLED', 'PARTIALLY_REFUNDED', 'REFUNDED'))
);

CREATE INDEX idx_orders_customer ON orders (customer_id, placed_at DESC);

CREATE TABLE refunds (
    id               UUID PRIMARY KEY,
    order_id         UUID         NOT NULL REFERENCES orders (id),
    amount_paise     BIGINT       NOT NULL CHECK (amount_paise > 0),
    reason           VARCHAR(500) NOT NULL,
    requested_by     UUID         NOT NULL,
    idempotency_key  VARCHAR(100) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL,
    -- Last line of defence against a double refund if the Redis idempotency record is lost.
    CONSTRAINT uq_refunds_idempotency UNIQUE (requested_by, idempotency_key)
);

CREATE INDEX idx_refunds_order ON refunds (order_id);
