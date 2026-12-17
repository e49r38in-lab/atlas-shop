package com.atlas.shop.payment;

import java.time.LocalDateTime;

/**
 * PG 추상화. 지금은 MockPaymentGateway만 있지만, 토스페이먼츠 테스트 키로 전환할 때
 * 이 인터페이스의 구현체만 TossPaymentGateway로 바꾸면 된다(서버에서만 시크릿 키 사용).
 */
public interface PaymentGateway {

    PaymentApproval approve(PaymentApprovalCommand command);

    String providerName();

    record PaymentApprovalCommand(String paymentKey, String orderNo, long amount, String method) {
    }

    record PaymentApproval(String paymentKey, String orderNo, long amount, String method,
                           String provider, LocalDateTime approvedAt) {
    }
}
