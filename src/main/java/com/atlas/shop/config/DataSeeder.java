package com.atlas.shop.config;

import com.atlas.shop.cart.CartService;
import com.atlas.shop.member.AuthService;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.member.Role;
import com.atlas.shop.order.OrderDtos;
import com.atlas.shop.order.OrderRepository;
import com.atlas.shop.order.OrderService;
import com.atlas.shop.payment.PaymentDtos;
import com.atlas.shop.payment.PaymentService;
import com.atlas.shop.product.Product;
import com.atlas.shop.product.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 데모/로컬 실행용 시드 데이터.
 * 실행 조건: test 프로필이 아니고 atlas.seed.enabled=true(기본값).
 * 데이터가 이미 있으면 아무것도 하지 않으므로 재시작해도 중복 생성되지 않는다.
 * 운영에서 데모 데이터를 넣지 않으려면 ATLAS_SEED_ENABLED=false.
 *  - admin@atlas.shop / admin1234  (ADMIN)
 *  - buyer@atlas.shop / password123 (MEMBER) - 상품 1을 결제완료한 주문 1건 보유 -> 리뷰 작성 가능
 */
@Component
@Profile("!test")
@ConditionalOnProperty(name = "atlas.seed.enabled", havingValue = "true", matchIfMissing = true)
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final MemberRepository memberRepository;
    private final AuthService authService;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final CartService cartService;
    private final PaymentService paymentService;

    public DataSeeder(MemberRepository memberRepository, AuthService authService,
                      ProductRepository productRepository, OrderRepository orderRepository,
                      OrderService orderService, CartService cartService, PaymentService paymentService) {
        this.memberRepository = memberRepository;
        this.authService = authService;
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.cartService = cartService;
        this.paymentService = paymentService;
    }

    @Override
    public void run(String... args) {
        if (memberRepository.count() == 0) {
            authService.createMember("admin@atlas.shop", "admin1234", "관리자", Role.ADMIN);
            authService.createMember("buyer@atlas.shop", "password123", "김구매", Role.MEMBER);
            log.info("[seed] members created: admin@atlas.shop / buyer@atlas.shop");
        }
        if (productRepository.count() == 0) {
            productRepository.save(new Product("무선 이어폰", 59_000, "노이즈 캔슬링 무선 이어폰 (데모 상품)", "전자", 20, null));
            productRepository.save(new Product("기계식 키보드", 89_000, "적축 기계식 키보드 (데모 상품)", "전자", 15, null));
            productRepository.save(new Product("스테인리스 텀블러", 24_000, "500ml 진공 단열 텀블러 (데모 상품)", "생활", 30, null));
            productRepository.save(new Product("데님 토트백", 39_000, "데일리 데님 토트백 (데모 상품)", "잡화", 12, null));
            log.info("[seed] products created: 4 items");
        }
        if (orderRepository.count() == 0) {
            Member buyer = memberRepository.findByEmail("buyer@atlas.shop").orElse(null);
            Product first = productRepository.findAllByOrderByIdAsc().stream().findFirst().orElse(null);
            if (buyer != null && first != null) {
                cartService.addItem(buyer.getId(), first.getId(), 1);
                OrderDtos.OrderCreateResult created = orderService.createOrder(buyer.getId(), "seed-demo-order-1");
                paymentService.confirm(buyer.getId(), new PaymentDtos.PaymentConfirmRequest(
                        created.order().orderId(), "mock_seed_payment_key", created.order().totalAmount(), "CARD"));
                log.info("[seed] buyer@atlas.shop paid order created for product '{}'", first.getName());
            }
        }
    }
}
