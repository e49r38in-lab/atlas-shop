package com.atlas.shop.payment;

import com.atlas.shop.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 데모용 목 PG. 실제 결제 아님.
 * paymentKey가 "fail_"로 시작하면 승인 거절을 시뮬레이션한다(실패 흐름 테스트용).
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    public static final String PROVIDER = "MOCK";

    @Override
    public PaymentApproval approve(PaymentApprovalCommand command) {
        if (command.paymentKey() == null || command.paymentKey().isBlank()) {
            throw ApiException.badRequest("PAYMENT_KEY_REQUIRED", "paymentKey가 필요합니다.");
        }
        if (command.paymentKey().startsWith("fail_")) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "PAYMENT_DECLINED",
                    "테스트 PG가 결제를 거절했습니다(데모: fail_ 접두사).");
        }
        return new PaymentApproval(command.paymentKey(), command.orderNo(), command.amount(),
                command.method(), PROVIDER, LocalDateTime.now());
    }

    @Override
    public String providerName() {
        return PROVIDER;
    }
}
