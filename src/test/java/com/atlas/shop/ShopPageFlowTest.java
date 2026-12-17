package com.atlas.shop;

import com.atlas.shop.member.Member;
import com.atlas.shop.order.Order;
import com.atlas.shop.order.OrderRepository;
import com.atlas.shop.product.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * MovieBox 화면 흐름(Cart.do -> Payment.do -> Order.do -> OrderComplete.jsp)을 옮긴 Thymeleaf 화면 테스트.
 * 로그인 폼 -> 상품 -> 장바구니 -> 결제 화면 -> 주문/결제 -> 주문 완료 -> 주문 내역.
 */
class ShopPageFlowTest extends IntegrationTestSupport {

    private static String hiddenValue(String html, String name) {
        Matcher m = Pattern.compile("name=\"" + name + "\"\\s+value=\"([^\"]*)\"").matcher(html);
        assertThat(m.find()).as("hidden input " + name + " in html").isTrue();
        return m.group(1);
    }

    @Test
    @DisplayName("화면 흐름: 로그인 폼 -> 상품 -> 장바구니 -> 결제 화면 -> 주문 완료 -> 주문 내역")
    void fullScreenFlow() throws Exception {
        Member buyer = member("screen@test.com", "화면회원");
        Product p = product("화면 상품", 15_000, 5);

        // 비로그인 접근은 로그인으로 redirect
        mockMvc.perform(get("/cart")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/checkout")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/orders")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));

        // 로그인 폼
        mockMvc.perform(get("/login")).andExpect(status().isOk())
                .andExpect(content().string(containsString("로그인")));
        mockMvc.perform(get("/signup")).andExpect(status().isOk())
                .andExpect(content().string(containsString("회원가입")));
        MvcResult loginResult = mockMvc.perform(post("/login")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", "screen@test.com").param("password", "password123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products"))
                .andReturn();
        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);

        // 로그인 실패는 오류 메시지와 함께 로그인 화면 유지
        mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", "screen@test.com").param("password", "wrong"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("이메일 또는 비밀번호가 올바르지 않습니다.")));

        // 홈 -> 상품 목록 redirect, 상품 목록/상세 화면
        mockMvc.perform(get("/")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/products"));
        mockMvc.perform(get("/products").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("화면 상품")))
                .andExpect(content().string(containsString("15,000원")));
        mockMvc.perform(get("/products/{id}", p.getId()).session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("화면 상품")))
                .andExpect(content().string(containsString("상품 리뷰")));

        // 장바구니 담기 (CartAdd.do) -> 장바구니 화면 (Cart.do)
        mockMvc.perform(post("/cart/add").session(session)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("productId", String.valueOf(p.getId())).param("quantity", "2"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/cart"));
        mockMvc.perform(get("/cart").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("화면 상품")))
                .andExpect(content().string(containsString("30,000원")));

        // 결제 화면 (Payment.do 대응): 서버 계산 금액이 hidden 값으로 렌더링된다
        MvcResult checkoutPage = mockMvc.perform(get("/checkout").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("결제")))
                .andExpect(content().string(containsString("30,000원")))
                .andReturn();
        String html = checkoutPage.getResponse().getContentAsString();
        String idempotencyKey = hiddenValue(html, "idempotencyKey");
        String paymentKey = hiddenValue(html, "paymentKey");
        String amount = hiddenValue(html, "amount");
        assertThat(amount).isEqualTo("30000");

        // 주문/결제 처리 (Order.do 대응) -> 주문 완료로 redirect
        MvcResult orderPost = mockMvc.perform(post("/checkout").session(session)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("idempotencyKey", idempotencyKey)
                        .param("paymentKey", paymentKey)
                        .param("amount", amount))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        List<Order> orders = orderRepository.findAllByMemberId(buyer.getId());
        assertThat(orders).hasSize(1);
        Order order = orders.get(0);
        assertThat(order.getStatus().name()).isEqualTo("PAID");
        assertThat(orderPost.getResponse().getRedirectedUrl()).isEqualTo("/orders/" + order.getId() + "/complete");

        // 주문 완료 화면 (OrderComplete.jsp 대응)
        mockMvc.perform(get("/orders/{id}/complete", order.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("주문 완료")))
                .andExpect(content().string(containsString(order.getOrderNo())))
                .andExpect(content().string(containsString("PAID")))
                .andExpect(content().string(containsString("30,000원")))
                .andExpect(content().string(containsString(paymentKey)));

        // 주문 내역
        mockMvc.perform(get("/orders").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString(order.getOrderNo())))
                .andExpect(content().string(containsString("PAID")));

        // 주문 완료 후 상품 상세/상세 재고 반영 및 장바구니 비움
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(3);
        mockMvc.perform(get("/cart").session(session)).andExpect(status().isOk())
                .andExpect(content().string(containsString("장바구니가 비어 있습니다.")));
    }

    @Test
    @DisplayName("결제 화면에서 금액을 변조해 제출하면 서버 검증 실패(400) 오류 화면과 PAYMENT_FAILED 이력이 남는다")
    void tamperedCheckoutPageShowsAmountMismatch() throws Exception {
        Member buyer = member("screentamper@test.com", "화면변조");
        Product p = product("변조화면 상품", 20_000, 3);
        MockHttpSession session = sessionFor(buyer);
        cartService.addItem(buyer.getId(), p.getId(), 1);

        MvcResult page = mockMvc.perform(get("/checkout").session(session))
                .andExpect(status().isOk()).andReturn();
        String html = page.getResponse().getContentAsString();
        String idempotencyKey = hiddenValue(html, "idempotencyKey");
        String paymentKey = hiddenValue(html, "paymentKey");

        mockMvc.perform(post("/checkout").session(session)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("idempotencyKey", idempotencyKey)
                        .param("paymentKey", paymentKey)
                        .param("amount", "1000"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("PAYMENT_AMOUNT_MISMATCH")));

        Order order = orderRepository.findAllByMemberId(buyer.getId()).get(0);
        assertThat(order.getStatus().name()).isEqualTo("PAYMENT_FAILED");
        assertThat(order.getTotalAmount()).isEqualTo(20_000);
        assertThat(productRepository.findById(p.getId()).orElseThrow().getStock()).isEqualTo(3);
    }
}
