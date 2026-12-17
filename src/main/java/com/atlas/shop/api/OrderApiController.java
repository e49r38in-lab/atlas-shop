package com.atlas.shop.api;

import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.member.Member;
import com.atlas.shop.order.OrderDtos;
import com.atlas.shop.order.OrderService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderApiController {

    private final OrderService orderService;
    private final SessionMemberResolver sessionMemberResolver;

    public OrderApiController(OrderService orderService, SessionMemberResolver sessionMemberResolver) {
        this.orderService = orderService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    /**
     * 장바구니 -> 주문 생성. 요청 본문에 totalAmount/amount 같은 값을 넣어도 전부 무시된다.
     * 금액은 항상 DB 상품 가격으로 서버가 계산한다. Idempotency-Key 헤더로 중복 주문을 방어한다.
     */
    @PostMapping
    public ResponseEntity<OrderDtos.OrderResponse> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) Map<String, Object> ignoredClientBody,
            HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        OrderDtos.OrderCreateResult result = orderService.createOrder(member.getId(), idempotencyKey);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.order());
    }

    @GetMapping
    public List<OrderDtos.OrderResponse> listOrders(HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return orderService.listOrders(member.getId());
    }

    @GetMapping("/{id}")
    public OrderDtos.OrderResponse getOrder(@PathVariable Long id, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return orderService.getOrder(member.getId(), member.isAdmin(), id);
    }

    @PostMapping("/{id}/cancel")
    public OrderDtos.OrderResponse cancelOrder(@PathVariable Long id, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return orderService.cancelOrder(member.getId(), id);
    }
}
