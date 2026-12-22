package com.supportos.tools.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "order_number", nullable = false, updatable = false)
    private String orderNumber;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "item_summary", nullable = false)
    private String itemSummary;

    @Column(name = "amount_paise", nullable = false, updatable = false)
    private long amountPaise;

    @Column(nullable = false, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column(name = "placed_at", nullable = false, updatable = false)
    private Instant placedAt;

    @Version
    private Long version;

    protected Order() {
    }

    public Order(String orderNumber, UUID customerId, String itemSummary, long amountPaise, Instant placedAt) {
        this(orderNumber, customerId, itemSummary, amountPaise, OrderStatus.PLACED, placedAt);
    }

    public Order(String orderNumber, UUID customerId, String itemSummary, long amountPaise, OrderStatus status,
                 Instant placedAt) {
        this.id = UUID.randomUUID();
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.itemSummary = itemSummary;
        this.amountPaise = amountPaise;
        this.currency = "INR";
        this.status = status;
        this.placedAt = placedAt;
    }

    void applyRefund(long totalRefundedPaise) {
        status = totalRefundedPaise >= amountPaise ? OrderStatus.REFUNDED : OrderStatus.PARTIALLY_REFUNDED;
    }

    public UUID getId() { return id; }
    public String getOrderNumber() { return orderNumber; }
    public UUID getCustomerId() { return customerId; }
    public String getItemSummary() { return itemSummary; }
    public long getAmountPaise() { return amountPaise; }
    public String getCurrency() { return currency; }
    public OrderStatus getStatus() { return status; }
    public Instant getPlacedAt() { return placedAt; }
}
