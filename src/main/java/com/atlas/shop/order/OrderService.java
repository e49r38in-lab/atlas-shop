package com.atlas.shop.order;

import com.atlas.shop.cart.CartItem;
import com.atlas.shop.cart.CartItemRepository;
import com.atlas.shop.common.ApiException;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.product.Product;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 주문 서비스.
 * MovieBox StoreController의 /Order.do(세션 장바구니 -> store_orders/store_order_items 저장)를
 * 옮기면서 다음을 보강했다.
 *  - 금액은 항상 DB 상품 가격으로 서버가 계산(클라이언트 금액 무시)
 *  - 주문 시점 가격 스냅샷(order_items.unit_price / product_name)
 *  - Idempotency-Key로 같은 주문이 두 번 생기지 않게 방어
 *  - 모든 상태 변화를 order_status_history에 기록
 */
@Service
public class OrderService {

    private static final DateTimeFormatter ORDER_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final CartItemRepository cartItemRepository;
    private final MemberRepository memberRepository;

    public OrderService(OrderRepository orderRepository, OrderItemRepository orderItemRepository,
                        OrderStatusHistoryRepository historyRepository, CartItemRepository cartItemRepository,
                        MemberRepository memberRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.historyRepository = historyRepository;
        this.cartItemRepository = cartItemRepository;
        this.memberRepository = memberRepository;
    }

    @Transactional
    public OrderDtos.OrderCreateResult createOrder(Long memberId, String idempotencyKey) {
        String key = normalizeKey(idempotencyKey);
        if (key != null) {
            Optional<Order> existing = orderRepository.findByMemberIdAndIdempotencyKey(memberId, key);
            if (existing.isPresent()) {
                return new OrderDtos.OrderCreateResult(toResponse(existing.get()), false);
            }
        }

        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> ApiException.unauthorized("LOGIN_REQUIRED", "로그인이 필요합니다."));
        List<CartItem> cartItems = cartItemRepository.findAllByMemberIdWithProduct(memberId);
        if (cartItems.isEmpty()) {
            throw ApiException.badRequest("CART_EMPTY", "장바구니가 비어 있어 주문을 만들 수 없습니다.");
        }

        // 1) 서버가 상품 테이블의 가격/재고를 기준으로 검증하고 금액을 계산한다.
        long totalAmount = 0;
        for (CartItem cartItem : cartItems) {
            Product product = cartItem.getProduct();
            int quantity = cartItem.getQuantity();
            if (quantity <= 0) {
                throw ApiException.badRequest("INVALID_QUANTITY", "장바구니 수량이 올바르지 않습니다.");
            }
            if (product.getStock() < quantity) {
                throw ApiException.badRequest("OUT_OF_STOCK",
                        "재고가 부족합니다. '" + product.getName() + "' 남은 수량: " + product.getStock());
            }
            totalAmount += product.getPrice() * quantity;
        }
        if (totalAmount < 0) {
            throw ApiException.badRequest("INVALID_AMOUNT", "주문 금액이 올바르지 않습니다.");
        }

        // 2) 주문(HEADER) 저장
        Order order = new Order(generateOrderNo(), member, totalAmount, key);
        orderRepository.save(order);

        // 3) 주문 상품(가격 스냅샷) 저장
        for (CartItem cartItem : cartItems) {
            Product product = cartItem.getProduct();
            orderItemRepository.save(new OrderItem(
                    order, product, product.getName(), product.getPrice(), cartItem.getQuantity()));
        }

        // 4) 상태 이력: null -> PENDING_PAYMENT
        historyRepository.save(new OrderStatusHistory(order, null, OrderStatus.PENDING_PAYMENT,
                "주문 생성(장바구니 -> 주문, 서버 금액 계산)"));
        orderRepository.flush();

        return new OrderDtos.OrderCreateResult(toResponse(order), true);
    }

    @Transactional(readOnly = true)
    public OrderDtos.OrderResponse getOrder(Long actorId, boolean admin, Long orderId) {
        Order order = orderRepository.findDetailById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "주문을 찾을 수 없습니다."));
        if (!admin && !order.getMember().getId().equals(actorId)) {
            throw ApiException.forbidden("ORDER_FORBIDDEN", "본인 주문만 조회할 수 있습니다.");
        }
        return toResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderResponse> listOrders(Long memberId) {
        List<OrderDtos.OrderResponse> results = new ArrayList<>();
        for (Order order : orderRepository.findAllByMemberId(memberId)) {
            results.add(toResponse(order));
        }
        return results;
    }

    /** 결제 전(PENDING_PAYMENT / PAYMENT_FAILED) 주문만 취소할 수 있다. 결제 완료 주문은 환불 흐름이 별도로 필요하다. */
    @Transactional
    public OrderDtos.OrderResponse cancelOrder(Long memberId, Long orderId) {
        Order order = orderRepository.findDetailById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "주문을 찾을 수 없습니다."));
        if (!order.getMember().getId().equals(memberId)) {
            throw ApiException.forbidden("ORDER_FORBIDDEN", "본인 주문만 취소할 수 있습니다.");
        }
        if (order.getStatus() == OrderStatus.PAID) {
            throw ApiException.conflict("ORDER_ALREADY_PAID", "결제 완료된 주문은 취소할 수 없습니다(환불 절차 필요).");
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return toResponse(order);
        }
        OrderStatus before = order.getStatus();
        order.cancel();
        historyRepository.save(new OrderStatusHistory(order, before, OrderStatus.CANCELLED, "사용자 요청으로 주문 취소"));
        return toResponse(order);
    }

    // 결제 서비스에서 상태 전이를 기록할 때 쓰는 헬퍼
    OrderStatusHistory recordHistory(Order order, OrderStatus from, OrderStatus to, String reason) {
        return historyRepository.save(new OrderStatusHistory(order, from, to, reason));
    }

    public OrderDtos.OrderResponse toResponse(Order order) {
        List<OrderDtos.OrderItemResponse> items = orderItemRepository.findAllByOrderId(order.getId()).stream()
                .map(OrderDtos.OrderItemResponse::from).toList();
        List<OrderDtos.OrderStatusHistoryResponse> history = historyRepository.findAllByOrderIdOrderByIdAsc(order.getId())
                .stream().map(OrderDtos.OrderStatusHistoryResponse::from).toList();
        return new OrderDtos.OrderResponse(
                order.getId(), order.getOrderNo(), order.getMember().getId(), order.getMember().getName(),
                order.getStatus().name(), order.getTotalAmount(), order.getPaymentKey(), order.getIdempotencyKey(),
                order.getCreatedAt(), order.getPaidAt(), items, history);
    }

    private String generateOrderNo() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "ORD-" + LocalDateTime.now().format(ORDER_NO_TIME) + "-" + suffix;
    }

    private String normalizeKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.length() > 100) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key는 100자 이하여야 합니다.");
        }
        return trimmed;
    }
}
