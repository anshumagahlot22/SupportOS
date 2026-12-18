package com.supportos.tools.order;

public enum OrderStatus {
    PLACED, SHIPPED, DELIVERED, CANCELLED, PARTIALLY_REFUNDED, REFUNDED;

    boolean isRefundable() {
        return this != CANCELLED && this != REFUNDED;
    }
}
