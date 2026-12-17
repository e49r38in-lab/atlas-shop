package com.atlas.shop.payment;

import com.atlas.shop.order.OrderDtos;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    public record PaymentConfirmRequest(
            @NotNull Long orderId,
            @NotBlank @Size(max = 200) String paymentKey,
            @NotNull Long amount,
            @Size(max = 30) String method) {
    }

    public record PaymentResponse(
            Long paymentId,
            Long orderId,
            String paymentKey,
            String provider,
            String method,
            long amount,
            String status,
            LocalDateTime createdAt,
            LocalDateTime approvedAt) {
        public static PaymentResponse from(Payment payment) {
            return new PaymentResponse(
                    payment.getId(), payment.getOrder().getId(), payment.getPaymentKey(), payment.getProvider(),
                    payment.getMethod(), payment.getAmount(), payment.getStatus().name(),
                    payment.getCreatedAt(), payment.getApprovedAt());
        }
    }

    public record PaymentConfirmResponse(
            OrderDtos.OrderResponse order,
            PaymentResponse payment,
            boolean idempotentReplay) {
    }
}
