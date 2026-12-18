package com.supportos.tools.api;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.tools.api.ToolDtos.CreateOrderRequest;
import com.supportos.tools.api.ToolDtos.OrderDetails;
import com.supportos.tools.api.ToolDtos.OrderResponse;
import com.supportos.tools.api.ToolDtos.RefundRequest;
import com.supportos.tools.api.ToolDtos.RefundResponse;
import com.supportos.tools.audit.Audited;
import com.supportos.tools.idempotency.IdempotencyAspect;
import com.supportos.tools.idempotency.Idempotent;
import com.supportos.tools.order.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Tools the AI agent (and human agents) call. Every call is audited; money moves are idempotent. */
@RestController
@RequestMapping("/api/tools")
public class ToolsController {

    private final OrderService orders;

    public ToolsController(OrderService orders) {
        this.orders = orders;
    }

    @GetMapping("/orders/{orderNumber}")
    @Audited("ORDER_LOOKUP")
    public OrderDetails order(@PathVariable String orderNumber) {
        return orders.get(orderNumber);
    }

    @GetMapping("/customers/{customerId}/orders")
    @Audited("CUSTOMER_ORDERS_LOOKUP")
    public List<OrderResponse> customerOrders(@PathVariable UUID customerId) {
        return orders.forCustomer(customerId);
    }

    @PostMapping("/orders")
    @Audited("ORDER_CREATE")
    public ResponseEntity<OrderResponse> createOrder(@AuthenticationPrincipal AuthenticatedUser user,
                                                     @Valid @RequestBody CreateOrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.create(user, request));
    }

    @PostMapping("/orders/{orderNumber}/refunds")
    @Audited("REFUND_CREATE")
    @Idempotent
    public ResponseEntity<RefundResponse> refund(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @PathVariable String orderNumber,
                                                 @RequestHeader(IdempotencyAspect.HEADER) String idempotencyKey,
                                                 @Valid @RequestBody RefundRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(orders.refund(user, orderNumber, request, idempotencyKey));
    }
}
