package com.atlas.shop.payment;

import com.atlas.shop.order.Order;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 결제 시도 기록. 한 주문에 실패 후 재시도가 가능하므로 order와 N:1이며,
 * payment_key는 PG 결제 승인 키(여기서는 목 게이트웨이 키)로 UNIQUE다.
 */
@Entity
@Table(name = "payments", uniqueConstraints = @UniqueConstraint(name = "uk_payments_payment_key", columnNames = "payment_key"))
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "payment_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "payment_key", nullable = false, length = 200)
    private String paymentKey;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(nullable = false, length = 30)
    private String method;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    protected Payment() {
    }

    public Payment(Order order, String paymentKey, String provider, String method,
                   long amount, PaymentStatus status, LocalDateTime approvedAt) {
        this.order = order;
        this.paymentKey = paymentKey;
        this.provider = provider;
        this.method = method;
        this.amount = amount;
        this.status = status;
        this.approvedAt = approvedAt;
    }

    public Long getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getPaymentKey() {
        return paymentKey;
    }

    public String getProvider() {
        return provider;
    }

    public String getMethod() {
        return method;
    }

    public long getAmount() {
        return amount;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getApprovedAt() {
        return approvedAt;
    }
}
