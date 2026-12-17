package com.atlas.shop.web;

import com.atlas.shop.cart.CartDtos;
import com.atlas.shop.cart.CartService;
import com.atlas.shop.common.SessionConst;
import com.atlas.shop.order.OrderDtos;
import com.atlas.shop.order.OrderService;
import com.atlas.shop.payment.PaymentDtos;
import com.atlas.shop.payment.PaymentService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * MovieBox 화면 흐름(/store/Cart.do -> /store/Payment.do -> /store/Order.do -> OrderComplete.jsp)을 옮긴 화면 컨트롤러.
 *  GET  /checkout            <- Payment.do  (결제 화면: 서버가 계산한 금액 미리보기)
 *  POST /checkout            <- Order.do    (주문 저장 + 서버 금액 검증 후 목 PG 승인 -> 주문완료로 리다이렉트)
 *  GET  /orders/{id}/complete<- OrderComplete.jsp
 *  GET  /orders              <- 주문 내역
 */
@Controller
public class OrderPageController {

    private final CartService cartService;
    private final OrderService orderService;
    private final PaymentService paymentService;

    public OrderPageController(CartService cartService, OrderService orderService, PaymentService paymentService) {
        this.cartService = cartService;
        this.orderService = orderService;
        this.paymentService = paymentService;
    }

    @GetMapping("/checkout")
    public String checkoutForm(HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        CartDtos.CartResponse cart = cartService.getCart(memberId);
        if (cart.items().isEmpty()) {
            return "redirect:/cart";
        }
        String idempotencyKey = (String) session.getAttribute(SessionConst.CHECKOUT_IDEMPOTENCY_KEY);
        if (idempotencyKey == null) {
            idempotencyKey = "checkout-" + UUID.randomUUID();
            session.setAttribute(SessionConst.CHECKOUT_IDEMPOTENCY_KEY, idempotencyKey);
        }
        model.addAttribute("cart", cart);
        model.addAttribute("checkoutKey", idempotencyKey);
        model.addAttribute("paymentKey", "mock_" + UUID.randomUUID());
        return "checkout";
    }

    @PostMapping("/checkout")
    public String checkout(@RequestParam String idempotencyKey,
                           @RequestParam String paymentKey,
                           @RequestParam long amount,
                           HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        OrderDtos.OrderCreateResult created = orderService.createOrder(memberId, idempotencyKey);
        OrderDtos.OrderResponse order = created.order();
        if ("PAID".equals(order.status())) {
            return "redirect:/orders/" + order.orderId() + "/complete";
        }
        PaymentDtos.PaymentConfirmResponse result = paymentService.confirm(memberId,
                new PaymentDtos.PaymentConfirmRequest(order.orderId(), paymentKey, amount, "CARD"));
        session.removeAttribute(SessionConst.CHECKOUT_IDEMPOTENCY_KEY);
        return "redirect:/orders/" + result.order().orderId() + "/complete";
    }

    @GetMapping("/orders/{id}/complete")
    public String orderComplete(@PathVariable Long id, HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        OrderDtos.OrderResponse order = orderService.getOrder(memberId, false, id);
        PaymentDtos.PaymentResponse payment = paymentService.findApprovedPayment(id).orElse(null);
        model.addAttribute("order", order);
        model.addAttribute("payment", payment);
        return "order/complete";
    }

    @GetMapping("/orders")
    public String orders(HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        List<OrderDtos.OrderResponse> orders = orderService.listOrders(memberId);
        model.addAttribute("orders", orders);
        return "orders";
    }

    @PostMapping("/orders/{id}/cancel")
    public String cancel(@PathVariable Long id, HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        orderService.cancelOrder(memberId, id);
        return "redirect:/orders";
    }

    private Long memberId(HttpSession session) {
        return (Long) session.getAttribute(SessionConst.LOGIN_MEMBER_ID);
    }
}
