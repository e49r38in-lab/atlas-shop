package com.atlas.shop;

import com.atlas.shop.analytics.UserBehaviorLogRepository;
import com.atlas.shop.cart.CartItemRepository;
import com.atlas.shop.cart.CartService;
import com.atlas.shop.member.AuthService;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.member.Role;
import com.atlas.shop.order.*;
import com.atlas.shop.payment.*;
import com.atlas.shop.product.Product;
import com.atlas.shop.product.ProductRepository;
import com.atlas.shop.review.ProductReviewRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 통합 테스트 공통 기반.
 * - 실제 Spring 컨텍스트 + H2(MySQL 모드) + MockMvc
 * - DataSeeder는 @Profile("!test")라 실행되지 않음
 * - 각 테스트 전에 FK 순서대로 데이터를 비워 테스트 간 독립성 보장
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestSupport {

    @Autowired protected MockMvc mockMvc;
    @Autowired protected MemberRepository memberRepository;
    @Autowired protected AuthService authService;
    @Autowired protected ProductRepository productRepository;
    @Autowired protected ProductReviewRepository reviewRepository;
    @Autowired protected CartItemRepository cartItemRepository;
    @Autowired protected CartService cartService;
    @Autowired protected OrderRepository orderRepository;
    @Autowired protected OrderItemRepository orderItemRepository;
    @Autowired protected OrderStatusHistoryRepository historyRepository;
    @Autowired protected OrderService orderService;
    @Autowired protected PaymentRepository paymentRepository;
    @Autowired protected PaymentService paymentService;
    @Autowired protected UserBehaviorLogRepository behaviorLogRepository;

    @BeforeEach
    void cleanDatabase() {
        behaviorLogRepository.deleteAll();
        paymentRepository.deleteAll();
        historyRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        reviewRepository.deleteAll();
        productRepository.deleteAll();
        memberRepository.deleteAll();
    }

    protected Member member(String email, String name) {
        return authService.createMember(email, "password123", name, Role.MEMBER);
    }

    protected Member admin(String email) {
        return authService.createMember(email, "admin1234", "관리자", Role.ADMIN);
    }

    /** BCrypt 해시 비용 없이 빠르게 회원만 만들고 싶을 때(로그인하지 않고 세션을 직접 심는 테스트용). */
    protected Member lightweightMember(String email, String name) {
        return memberRepository.save(new Member(email, "not-used-hash", name, Role.MEMBER));
    }

    protected Product product(String name, long price, int stock) {
        return productRepository.save(new Product(name, price, name + " 설명", "테스트", stock, null));
    }

    protected MockHttpSession sessionFor(Member member) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("ATLAS_LOGIN_MEMBER_ID", member.getId());
        return session;
    }

    /** 실제 로그인 API를 호출해 세션을 얻는다(인증 흐름 검증 포함). */
    protected MockHttpSession loginViaApi(String email, String rawPassword) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + rawPassword + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    /** 장바구니 -> 주문 -> 결제 승인까지 실제 흐름으로 실행해 PAID 주문을 만든다. */
    protected OrderDtos.OrderResponse buyProduct(Member buyer, Product product, int quantity) {
        cartService.addItem(buyer.getId(), product.getId(), quantity);
        OrderDtos.OrderCreateResult created = orderService.createOrder(buyer.getId(), "order-" + UUID.randomUUID());
        PaymentDtos.PaymentConfirmResponse confirmed = paymentService.confirm(buyer.getId(),
                new PaymentDtos.PaymentConfirmRequest(created.order().orderId(),
                        "pay_" + UUID.randomUUID(), created.order().totalAmount(), "CARD"));
        return confirmed.order();
    }
}
