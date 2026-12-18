package com.supportos.tools.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    Optional<Refund> findByRequestedByAndIdempotencyKey(UUID requestedBy, String idempotencyKey);

    List<Refund> findByOrderIdOrderByCreatedAt(UUID orderId);

    @Query("select coalesce(sum(r.amountPaise), 0) from Refund r where r.order.id = :orderId")
    long totalRefundedPaise(UUID orderId);
}
