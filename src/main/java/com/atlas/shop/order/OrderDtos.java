package com.atlas.shop.order;

import java.time.LocalDateTime;
import java.util.List;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record OrderItemResponse(
            Long orderItemId,
            Long productId,
            String productName,
            long unitPrice,
            int quantity,
            long lineAmount) {
        public static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(
                    item.getId(), item.getProduct().getId(), item.getProductName(),
                    item.getUnitPrice(), item.getQuantity(), item.getLineAmount());
        }
    }

    public record OrderStatusHistoryResponse(
            Long historyId,
            String fromStatus,
            String toStatus,
            String reason,
            LocalDateTime changedAt) {
        public static OrderStatusHistoryResponse from(OrderStatusHistory history) {
            return new OrderStatusHistoryResponse(
                    history.getId(),
                    history.getFromStatus() == null ? null : history.getFromStatus().name(),
                    history.getToStatus().name(),
                    history.getReason(),
                    history.getChangedAt());
        }
    }

    public record OrderResponse(
            Long orderId,
            String orderNo,
            Long memberId,
            String memberName,
            String status,
            long totalAmount,
            String paymentKey,
            String idempotencyKey,
            LocalDateTime createdAt,
            LocalDateTime paidAt,
            List<OrderItemResponse> items,
            List<OrderStatusHistoryResponse> history) {
    }

    /** 주문 생성 결과: created=false면 같은 Idempotency-Key로 재요청된 기존 주문이다. */
    public record OrderCreateResult(OrderResponse order, boolean created) {
    }
}
