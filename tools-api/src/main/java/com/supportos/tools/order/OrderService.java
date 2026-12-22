package com.supportos.tools.order;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.common.web.ApiException;
import com.supportos.tools.api.ToolDtos.CreateOrderRequest;
import com.supportos.tools.api.ToolDtos.OrderDetails;
import com.supportos.tools.api.ToolDtos.OrderResponse;
import com.supportos.tools.api.ToolDtos.RefundRequest;
import com.supportos.tools.api.ToolDtos.RefundResponse;
import com.supportos.tools.config.ToolsProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class OrderService {

    /** Refund states come only from real refunds, never from order creation. */
    private static final Set<OrderStatus> INITIAL_STATUSES =
            Set.of(OrderStatus.PLACED, OrderStatus.SHIPPED, OrderStatus.DELIVERED);

    private final OrderRepository orders;
    private final RefundRepository refunds;
    private final ToolsProperties props;
    private final Clock clock = Clock.systemUTC();

    public OrderService(OrderRepository orders, RefundRepository refunds, ToolsProperties props) {
        this.orders = orders;
        this.refunds = refunds;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public OrderDetails get(String orderNumber) {
        Order order = orders.findByOrderNumber(orderNumber).orElseThrow(() -> ApiException.notFound("Order"));
        List<RefundResponse> history = refunds.findByOrderIdOrderByCreatedAt(order.getId()).stream()
                .map(RefundResponse::from)
                .toList();
        return new OrderDetails(OrderResponse.from(order, refunds.totalRefundedPaise(order.getId())), history);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> forCustomer(UUID customerId) {
        return orders.findTop20ByCustomerIdOrderByPlacedAtDesc(customerId).stream()
                .map(o -> OrderResponse.from(o, refunds.totalRefundedPaise(o.getId())))
                .toList();
    }

    @Transactional
    public OrderResponse create(AuthenticatedUser actor, CreateOrderRequest req) {
        if (actor.role() != Role.ADMIN) {
            throw ApiException.forbidden("Only admins can create orders");
        }
        if (orders.existsByOrderNumber(req.orderNumber())) {
            throw ApiException.conflict("ORDER_EXISTS", "Order " + req.orderNumber() + " already exists");
        }
        OrderStatus status = req.status() == null ? OrderStatus.PLACED : req.status();
        if (!INITIAL_STATUSES.contains(status)) {
            throw new ApiException(400, "INVALID_STATUS", "A new order can only be PLACED, SHIPPED or DELIVERED");
        }
        Order order = orders.save(new Order(req.orderNumber(), req.customerId(), req.itemSummary().trim(),
                Money.toPaise(req.amount()), status, clock.instant()));
        return OrderResponse.from(order, 0);
    }

    /**
     * Idempotent by (actor, key): the same key returns the refund made the first time, even
     * if the Redis idempotency record has expired or Redis was down.
     */
    @Transactional
    public RefundResponse refund(AuthenticatedUser actor, String orderNumber, RefundRequest req,
                                 String idempotencyKey) {
        Optional<Refund> existing = refunds.findByRequestedByAndIdempotencyKey(actor.userId(), idempotencyKey);
        if (existing.isPresent()) {
            return RefundResponse.from(existing.get());
        }
        long amount = Money.toPaise(req.amount());
        if (actor.role() == Role.AGENT && req.amount().compareTo(props.agentRefundLimit()) > 0) {
            throw new ApiException(403, "REFUND_LIMIT_EXCEEDED",
                    "Refunds above INR " + props.agentRefundLimit().toPlainString() + " need an admin");
        }
        Order order = orders.findByOrderNumberForUpdate(orderNumber)
                .orElseThrow(() -> ApiException.notFound("Order"));
        if (!order.getStatus().isRefundable()) {
            throw new ApiException(422, "ORDER_NOT_REFUNDABLE", "Order is " + order.getStatus());
        }
        long alreadyRefunded = refunds.totalRefundedPaise(order.getId());
        if (alreadyRefunded + amount > order.getAmountPaise()) {
            throw new ApiException(422, "REFUND_EXCEEDS_ORDER", "Only INR "
                    + Money.toRupees(order.getAmountPaise() - alreadyRefunded).toPlainString() + " can be refunded");
        }
        Refund refund = refunds.save(new Refund(order, amount, req.reason().trim(), actor.userId(), idempotencyKey,
                clock.instant()));
        order.applyRefund(alreadyRefunded + amount);
        return RefundResponse.from(refund);
    }
}
