package com.atlas.shop;

import com.atlas.shop.member.Member;
import com.atlas.shop.order.OrderDtos;
import com.atlas.shop.payment.PaymentDtos;
import com.atlas.shop.payment.PaymentStatus;
import com.atlas.shop.product.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 장바구니 -> 주문 -> 결제 승인 흐름, 서버 금액 검증, idempotency, 멱등 결제, 상태 이력 테스트.
 * MovieBox의 약점(클라이언트가 보낸 amount를 그대로 저장)을 서버 검증으로 보완한 부분을 집중 검증한다.
 */
class OrderPaymentFlowTest extends IntegrationTestSupport {

    @Test
    @DisplayName("Cart -> Order -> Payment 승인: 서버 금액 계산·가격 스냅샷·재고 차감·장바구니 비움·상태 이력")
    void cartToOrderToPaymentHappyPath() throws Exception {
        Member buyer = member("flow@test.com", "구매자");
        Product earphone = product("무선 이어폰", 10_000, 5);
        Product tumbler = product("텀블러", 2_500, 3);
        MockHttpSession session = loginViaApi("flow@test.com", "password123");

        // 1) 장바구니
        mockMvc.perform(post("/api/cart/items").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":" + earphone.getId() + ",\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(20_000))
                .andExpect(jsonPath("$.itemCount").value(2));
        mockMvc.perform(post("/api/cart/items").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":" + tumbler.getId() + ",\"quantity\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(27_500))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.itemCount").value(5));
        // 같은 상품 다시 담기 -> 수량 합산
        mockMvc.perform(post("/api/cart/items").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":" + earphone.getId() + ",\"quantity\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(37_500));
        // 원래대로 되돌리기 위해 earphone 수량을 2로 수정
        Long earphoneItemId = cartItemRepository.findByMemberIdAndProductId(buyer.getId(), earphone.getId()).orElseThrow().getId();
        mockMvc.perform(patch("/api/cart/items/{id}", earphoneItemId).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(27_500));

        // 2) 주문 생성: 클라이언트가 totalAmount/amount/price를 1원으로 조작해 보내도 무시된다
        MvcResult orderResult = mockMvc.perform(post("/api/orders").session(session)
                        .header("Idempotency-Key", "idem-flow-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"totalAmount\":1,\"amount\":1,\"price\":0,\"unitPrice\":0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalAmount").value(27_500))
                .andExpect(jsonPath("$.idempotencyKey").value("idem-flow-1"))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].productName").value("무선 이어폰"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(10_000))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].lineAmount").value(20_000))
                .andExpect(jsonPath("$.items[1].unitPrice").value(2_500))
                .andExpect(jsonPath("$.items[1].lineAmount").value(7_500))
                .andExpect(jsonPath("$.history", hasSize(1)))
                .andExpect(jsonPath("$.history[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$.history[0].toStatus").value("PENDING_PAYMENT"))
                .andReturn();
        Long orderId = orderRepository.findAll().get(0).getId();

        // 3) 결제 승인: 서버 계산 금액과 같은 amount로 confirm
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + orderId + ",\"paymentKey\":\"pay_flow_ok\",\"amount\":27500,\"method\":\"CARD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PAID"))
                .andExpect(jsonPath("$.order.paymentKey").value("pay_flow_ok"))
                .andExpect(jsonPath("$.order.paidAt").isNotEmpty())
                .andExpect(jsonPath("$.order.history", hasSize(2)))
                .andExpect(jsonPath("$.order.history[1].fromStatus").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.order.history[1].toStatus").value("PAID"))
                .andExpect(jsonPath("$.payment.status").value("APPROVED"))
                .andExpect(jsonPath("$.payment.provider").value("MOCK"))
                .andExpect(jsonPath("$.payment.amount").value(27_500))
                .andExpect(jsonPath("$.idempotentReplay").value(false));

        // 4) 부수 효과: 재고 차감, 장바구니 비움, 주문 조회/목록
        assertThat(productRepository.findById(earphone.getId()).orElseThrow().getStock()).isEqualTo(3);
        assertThat(productRepository.findById(tumbler.getId()).orElseThrow().getStock()).isZero();
        mockMvc.perform(get("/api/cart").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.totalAmount").value(0));
        mockMvc.perform(get("/api/orders/{id}", orderId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));
        mockMvc.perform(get("/api/orders").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].orderId").value(orderId));
        assertThat(orderResult.getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("금액 변조(서버 금액과 불일치)는 400 PAYMENT_AMOUNT_MISMATCH로 거절되고 실패 이력이 남는다")
    void tamperedAmountIsRejectedAndRecorded() throws Exception {
        Member buyer = member("tamper@test.com", "변조시도");
        Product p = product("변조 상품", 10_000, 5);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderResponse order = orderService.createOrder(buyer.getId(), "idem-tamper").order();
        assertThat(order.totalAmount()).isEqualTo(10_000);

        // 1,000원만 결제 시도 -> 거절
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_bad\",\"amount\":1000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_MISMATCH"))
                .andExpect(jsonPath("$.message").value(containsString("요청 1000원")))
                .andExpect(jsonPath("$.message").value(containsString("주문 금액 10000원")));

        // 주문은 PAYMENT_FAILED로 남고, 실패 이력/결제 시도가 기록되며, 재고/장바구니는 그대로
        mockMvc.perform(get("/api/orders/{id}", order.orderId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.history", hasSize(2)))
                .andExpect(jsonPath("$.history[1].fromStatus").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.history[1].toStatus").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.history[1].reason").value(containsString("결제 금액 검증 실패")));
        var failedPayment = paymentRepository.findByPaymentKey("pay_bad").orElseThrow();
        assertThat(failedPayment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failedPayment.getAmount()).isEqualTo(1_000);
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(5);
        assertThat(cartItemRepository.findAllByMemberIdWithProduct(buyer.getId())).hasSize(1);
        assertThat(paymentRepository.count()).isEqualTo(1);

        // 실패한 paymentKey는 재사용 불가
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_bad\",\"amount\":10000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_KEY_ALREADY_USED"));

        // 새 paymentKey + 올바른 금액으로 재시도 -> 성공, 이력 3단계
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_retry_ok\",\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PAID"))
                .andExpect(jsonPath("$.order.history", hasSize(3)))
                .andExpect(jsonPath("$.order.history[1].toStatus").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.order.history[2].fromStatus").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.order.history[2].toStatus").value("PAID"));
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(4);
        assertThat(cartItemRepository.findAllByMemberIdWithProduct(buyer.getId())).isEmpty();
    }

    @Test
    @DisplayName("주문 생성 후 상품 가격이 바뀌어도 검증 기준은 주문 시점 스냅샷 금액이다")
    void priceSnapshotIsUsedForVerification() throws Exception {
        Member buyer = member("snap@test.com", "스냅샷");
        Product p = product("스냅샷 상품", 10_000, 5);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderResponse order = orderService.createOrder(buyer.getId(), "idem-snapshot").order();
        assertThat(order.totalAmount()).isEqualTo(10_000);

        // 주문 후 상품 가격을 99,999원으로 변경
        p.update(p.getName(), 99_999, p.getDescription(), p.getCategory(), p.getStock(), null);
        productRepository.save(p);

        // 새 가격(99,999원)으로 결제 시도 -> 주문 스냅샷 금액(10,000원)과 불일치로 거절
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_new_price\",\"amount\":99999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_AMOUNT_MISMATCH"));

        // 주문 시점 금액(10,000원)으로 결제 -> 승인, 주문 항목 단가는 여전히 10,000원
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_old_price\",\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PAID"))
                .andExpect(jsonPath("$.order.totalAmount").value(10_000))
                .andExpect(jsonPath("$.order.items[0].unitPrice").value(10_000));
    }

    @Test
    @DisplayName("Idempotency-Key: 같은 키로 주문을 두 번 요청해도 주문은 하나만 생긴다")
    void idempotencyKeyReturnsSameOrder() throws Exception {
        Member buyer = member("idem@test.com", "멱등");
        Member other = member("idem2@test.com", "다른회원");
        Product p = product("멱등 상품", 4_000, 10);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 2);
        MvcResult first = mockMvc.perform(post("/api/orders").session(session).header("Idempotency-Key", "same-key"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(8_000))
                .andReturn();
        Long firstOrderId = orderRepository.findAll().get(0).getId();

        // 같은 회원이 같은 키로 다시 요청 -> 200 OK + 같은 주문
        mockMvc.perform(post("/api/orders").session(session).header("Idempotency-Key", "same-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(firstOrderId))
                .andExpect(jsonPath("$.orderNo").value(orderRepository.findById(firstOrderId).orElseThrow().getOrderNo()));
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(orderItemRepository.count()).isEqualTo(1);

        // 다른 회원은 같은 키 문자열을 써도 자기 주문이 새로 생긴다 (회원별 키)
        cartService.addItem(other.getId(), p.getId(), 1);
        mockMvc.perform(post("/api/orders").session(sessionFor(other)).header("Idempotency-Key", "same-key"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(4_000));
        assertThat(orderRepository.count()).isEqualTo(2);

        // 키 없이 두 번 요청하면 각각 새 주문
        Member noKey = member("idem3@test.com", "노키");
        cartService.addItem(noKey.getId(), p.getId(), 1);
        mockMvc.perform(post("/api/orders").session(sessionFor(noKey))).andExpect(status().isCreated());
        mockMvc.perform(post("/api/orders").session(sessionFor(noKey))).andExpect(status().isCreated());
        assertThat(orderRepository.findAllByMemberId(noKey.getId())).hasSize(2);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("결제 confirm 멱등성: 같은 paymentKey로 두 번 confirm해도 승인·재고 차감은 한 번만")
    void duplicatePaymentConfirmIsIdempotent() throws Exception {
        Member buyer = member("dup@test.com", "중복결제");
        Product p = product("중복결제 상품", 5_000, 5);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 2);
        OrderDtos.OrderResponse order = orderService.createOrder(buyer.getId(), "idem-dup").order();

        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_dup_key\",\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.order.status").value("PAID"));
        Long paymentId = paymentRepository.findByPaymentKey("pay_dup_key").orElseThrow().getId();

        // 같은 요청 반복 -> 200 + 기존 결제 결과(idempotentReplay=true)
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_dup_key\",\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.payment.paymentId").value(paymentId))
                .andExpect(jsonPath("$.order.status").value("PAID"));

        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(3); // 5 - 2 (한 번만)
        OrderDtos.OrderResponse reloaded = orderService.getOrder(buyer.getId(), false, order.orderId());
        assertThat(reloaded.history()).hasSize(2); // PENDING -> PAID 이력 1개만
        assertThat(reloaded.history().stream().filter(h -> h.toStatus().equals("PAID")).count()).isEqualTo(1);

        // 이미 PAID인 주문에 다른 paymentKey로 또 결제 시도 -> 409 ORDER_ALREADY_PAID
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_another\",\"amount\":10000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_ALREADY_PAID"));
    }

    @Test
    @DisplayName("다른 주문에서 사용한 paymentKey는 재사용할 수 없다 (409)")
    void paymentKeyCannotBeReusedAcrossOrders() throws Exception {
        Member buyer = member("reuse@test.com", "재사용");
        Product p = product("재사용 상품", 3_000, 10);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderResponse first = orderService.createOrder(buyer.getId(), "order-1").order();
        paymentService.confirm(buyer.getId(), new PaymentDtos.PaymentConfirmRequest(
                first.orderId(), "shared_payment_key", first.totalAmount(), "CARD"));

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderResponse second = orderService.createOrder(buyer.getId(), "order-2").order();

        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + second.orderId() + ",\"paymentKey\":\"shared_payment_key\",\"amount\":3000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_KEY_ALREADY_USED"));
        assertThat(orderService.getOrder(buyer.getId(), false, second.orderId()).status()).isEqualTo("PENDING_PAYMENT");
    }

    @Test
    @DisplayName("PG 승인 거절(fail_ 키) -> 402, 주문 PAYMENT_FAILED 이력 기록, 새 키로 재시도 성공")
    void gatewayDeclineMarksFailedAndCanRetry() throws Exception {
        Member buyer = member("fail@test.com", "거절");
        Product p = product("거절 상품", 7_000, 5);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderResponse order = orderService.createOrder(buyer.getId(), "idem-fail").order();

        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"fail_test_key\",\"amount\":7000}"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PAYMENT_DECLINED"));

        OrderDtos.OrderResponse failed = orderService.getOrder(buyer.getId(), false, order.orderId());
        assertThat(failed.status()).isEqualTo("PAYMENT_FAILED");
        assertThat(failed.history()).hasSize(2);
        assertThat(failed.history().get(1).reason()).contains("PG 승인 거절");
        assertThat(paymentRepository.findByPaymentKey("fail_test_key").orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(5);

        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_after_decline\",\"amount\":7000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PAID"));
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(4);
    }

    @Test
    @DisplayName("재고 부족/빈 장바구니/취소/권한 오류 처리")
    void stockCartCancelAndAuthErrors() throws Exception {
        Member buyer = member("etc@test.com", "기타");
        Member stranger = member("stranger2@test.com", "타인");
        Product p = product("재고 상품", 6_000, 2);
        MockHttpSession session = sessionFor(buyer);

        // 빈 장바구니로 주문 -> 400 CART_EMPTY
        mockMvc.perform(post("/api/orders").session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CART_EMPTY"));
        // 재고 초과 -> 400 OUT_OF_STOCK
        mockMvc.perform(post("/api/cart/items").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":" + p.getId() + ",\"quantity\":3}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
        // 비로그인 주문 -> 401
        mockMvc.perform(post("/api/orders")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));

        // 정상 담기(2개) -> 주문 생성 후 다른 흐름에서 재고가 소진됐다고 가정
        cartService.addItem(buyer.getId(), p.getId(), 2);
        OrderDtos.OrderResponse order = orderService.createOrder(buyer.getId(), "idem-stock").order();

        // 타인은 주문 조회/결제 불가 -> 403
        mockMvc.perform(get("/api/orders/{id}", order.orderId()).session(sessionFor(stranger)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_FORBIDDEN"));
        mockMvc.perform(post("/api/payments/confirm").session(sessionFor(stranger))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_stranger\",\"amount\":12000}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_FORBIDDEN"));

        // 재고 소진 시뮬레이션 -> 결제 시 409 OUT_OF_STOCK, 주문 PAYMENT_FAILED
        p.update(p.getName(), p.getPrice(), p.getDescription(), p.getCategory(), 1, null);
        productRepository.save(p);
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_oos\",\"amount\":12000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
        assertThat(orderService.getOrder(buyer.getId(), false, order.orderId()).status()).isEqualTo("PAYMENT_FAILED");

        // 결제 전(PAYMENT_FAILED) 주문 취소 -> CANCELLED + 이력
        mockMvc.perform(post("/api/orders/{id}/cancel", order.orderId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.history[2].toStatus").value("CANCELLED"));

        // 취소된 주문은 결제 불가 -> 409 ORDER_CANCELLED
        mockMvc.perform(post("/api/payments/confirm").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":" + order.orderId() + ",\"paymentKey\":\"pay_cancelled\",\"amount\":12000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_CANCELLED"));

        // 결제 완료 주문은 취소 불가(환불 별도) -> 409 ORDER_ALREADY_PAID
        // (앞의 실패 주문의 장바구니가 남아 있으므로 비운 뒤 새 상품으로 진행)
        cartService.clear(buyer.getId());
        Product p2 = product("취소불가 상품", 1_000, 3);
        OrderDtos.OrderResponse paid = buyProduct(buyer, p2, 1);
        mockMvc.perform(post("/api/orders/{id}/cancel", paid.orderId()).session(session))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_ALREADY_PAID"));
    }
}
