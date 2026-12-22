package com.supportos.tools.api;

import com.supportos.tools.order.Money;
import com.supportos.tools.order.Order;
import com.supportos.tools.order.OrderStatus;
import com.supportos.tools.order.Refund;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ToolDtos {

    private ToolDtos() {
    }

    public record RefundRequest(
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 9, fraction = 2) BigDecimal amount,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record CreateOrderRequest(
            @NotBlank @Pattern(regexp = "ORD-\\d{4,10}") String orderNumber,
            @NotNull UUID customerId,
            @NotBlank @Size(max = 200) String itemSummary,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 9, fraction = 2) BigDecimal amount,
            // optional fulfilment state for seeding demo or imported orders; defaults to PLACED
            OrderStatus status) {
    }

    public record OrderResponse(UUID id, String orderNumber, UUID customerId, String itemSummary,
                                BigDecimal amount, BigDecimal refundedAmount, String currency,
                                OrderStatus status, Instant placedAt) {

        public static OrderResponse from(Order o, long refundedPaise) {
            return new OrderResponse(o.getId(), o.getOrderNumber(), o.getCustomerId(), o.getItemSummary(),
                    Money.toRupees(o.getAmountPaise()), Money.toRupees(refundedPaise), o.getCurrency(),
                    o.getStatus(), o.getPlacedAt());
        }
    }

    public record RefundResponse(UUID id, String orderNumber, BigDecimal amount, String reason,
                                 UUID requestedBy, Instant createdAt, OrderStatus orderStatus) {

        public static RefundResponse from(Refund r) {
            return new RefundResponse(r.getId(), r.getOrder().getOrderNumber(), Money.toRupees(r.getAmountPaise()),
                    r.getReason(), r.getRequestedBy(), r.getCreatedAt(), r.getOrder().getStatus());
        }
    }

    public record OrderDetails(OrderResponse order, List<RefundResponse> refunds) {
    }
}
