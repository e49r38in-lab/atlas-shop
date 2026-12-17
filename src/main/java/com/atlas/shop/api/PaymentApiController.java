package com.atlas.shop.api;

import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.member.Member;
import com.atlas.shop.payment.PaymentDtos;
import com.atlas.shop.payment.PaymentService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payments")
public class PaymentApiController {

    private final PaymentService paymentService;
    private final SessionMemberResolver sessionMemberResolver;

    public PaymentApiController(PaymentService paymentService, SessionMemberResolver sessionMemberResolver) {
        this.paymentService = paymentService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    /**
     * 결제 승인(confirm). body.amount는 클라이언트가 보낸 금액이므로 서버가 주문.totalAmount와 대조한다.
     * 불일치하면 400 PAYMENT_AMOUNT_MISMATCH, 주문은 PAYMENT_FAILED로 기록된다.
     */
    @PostMapping("/confirm")
    public PaymentDtos.PaymentConfirmResponse confirm(@Valid @RequestBody PaymentDtos.PaymentConfirmRequest request,
                                                      HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return paymentService.confirm(member.getId(), request);
    }
}
