package com.atlas.shop.payment;

import com.atlas.shop.cart.CartItemRepository;
import com.atlas.shop.common.ApiException;
import com.atlas.shop.order.Order;
import com.atlas.shop.order.OrderItem;
import com.atlas.shop.order.OrderItemRepository;
import com.atlas.shop.order.OrderRepository;
import com.atlas.shop.order.OrderService;
import com.atlas.shop.order.OrderStatus;
import com.atlas.shop.order.OrderStatusHistory;
import com.atlas.shop.order.OrderStatusHistoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 결제 승인 서비스.
 *
 * MovieBox PaymentController는 클라이언트가 보낸 amount를 검증 없이 그대로 저장했다.
 * atlas-shop에서는 confirm 시 다음을 서버에서 강제한다.
 *  1) 주문 소유자/상태 확인 (PENDING_PAYMENT 또는 PAYMENT_FAILED에서만 시도 가능)
 *  2) 결제 요청 금액 == 주문.total_amount(서버가 상품 가격으로 계산해 둔 값) 대조 -> 불일치 시 거절
 *  3) 재고 재확인 후 PG 승인 호출 -> 승인 시에만 PAID + 재고 차감 + 장바구니 비움
 *  4) paymentKey 단위 멱등성: 같은 키로 다시 confirm해도 승인/재고 차감이 한 번만 일어남
 *  5) 모든 상태 전이를 order_status_history에 기록(실패도 기록)
 */
@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final OrderService orderService;
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final CartItemRepository cartItemRepository;

    public PaymentService(OrderRepository orderRepository, OrderItemRepository orderItemRepository,
                          OrderStatusHistoryRepository historyRepository, OrderService orderService,
                          PaymentRepository paymentRepository, PaymentGateway paymentGateway,
                          CartItemRepository cartItemRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.historyRepository = historyRepository;
        this.orderService = orderService;
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.cartItemRepository = cartItemRepository;
    }

    @Transactional(readOnly = true)
    public Optional<PaymentDtos.PaymentResponse> findApprovedPayment(Long orderId) {
        return paymentRepository.findFirstByOrderIdAndStatusOrderByIdDesc(orderId, PaymentStatus.APPROVED)
                .map(PaymentDtos.PaymentResponse::from);
    }

    /** 실패 기록(주문 상태/이력/결제 시도)을 남기고 예외를 던지므로 noRollbackFor로 커밋시킨다. */
    @Transactional(noRollbackFor = ApiException.class)
    public PaymentDtos.PaymentConfirmResponse confirm(Long memberId, PaymentDtos.PaymentConfirmRequest request) {
        if (request.orderId() == null || request.paymentKey() == null || request.paymentKey().isBlank()) {
            throw ApiException.badRequest("INVALID_PAYMENT_REQUEST", "orderId와 paymentKey가 필요합니다.");
        }
        if (request.amount() == null) {
            throw ApiException.badRequest("PAYMENT_AMOUNT_REQUIRED", "결제 금액(amount)이 필요합니다.");
        }
        String paymentKey = request.paymentKey().trim();
        String method = (request.method() == null || request.method().isBlank())
                ? "CARD" : request.method().trim().toUpperCase();

        Order order = orderRepository.findDetailById(request.orderId())
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "주문을 찾을 수 없습니다."));
        if (!order.getMember().getId().equals(memberId)) {
            throw ApiException.forbidden("ORDER_FORBIDDEN", "본인 주문만 결제할 수 있습니다.");
        }

        // 4) paymentKey 멱등성: 이미 처리된 결제 키면 기존 결과를 그대로 돌려준다(재승인/재차감 없음).
        Optional<Payment> existingPayment = paymentRepository.findByPaymentKey(paymentKey);
        if (existingPayment.isPresent()) {
            Payment payment = existingPayment.get();
            if (!payment.getOrder().getId().equals(order.getId())) {
                throw ApiException.conflict("PAYMENT_KEY_ALREADY_USED", "다른 주문에서 이미 사용된 paymentKey입니다.");
            }
            if (payment.getStatus() == PaymentStatus.APPROVED) {
                return new PaymentDtos.PaymentConfirmResponse(
                        orderService.toResponse(order), PaymentDtos.PaymentResponse.from(payment), true);
            }
            throw ApiException.conflict("PAYMENT_KEY_ALREADY_USED",
                    "이전에 실패한 결제 키입니다. 새 paymentKey로 다시 시도해 주세요.");
        }

        if (order.getStatus() == OrderStatus.PAID) {
            throw ApiException.conflict("ORDER_ALREADY_PAID", "이미 결제 완료된 주문입니다.");
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            throw ApiException.conflict("ORDER_CANCELLED", "취소된 주문은 결제할 수 없습니다.");
        }
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT && order.getStatus() != OrderStatus.PAYMENT_FAILED) {
            throw ApiException.conflict("INVALID_ORDER_STATUS", "결제할 수 없는 주문 상태입니다: " + order.getStatus());
        }

        OrderStatus before = order.getStatus();

        // 2) 서버 금액 검증: 클라이언트가 보낸 amount를 주문의 서버 계산 금액과 대조한다.
        if (request.amount() != order.getTotalAmount()) {
            String reason = "결제 금액 검증 실패: 요청 " + request.amount()
                    + "원 / 주문 금액 " + order.getTotalAmount() + "원";
            order.markPaymentFailed();
            historyRepository.save(new OrderStatusHistory(order, before, OrderStatus.PAYMENT_FAILED, reason));
            paymentRepository.save(new Payment(order, paymentKey, paymentGateway.providerName(), method,
                    request.amount(), PaymentStatus.FAILED, null));
            throw ApiException.badRequest("PAYMENT_AMOUNT_MISMATCH", reason);
        }

        // 3-a) 재고 재확인(주문 생성 후 다른 주문이 재고를 소진했을 수 있음)
        List<OrderItem> items = orderItemRepository.findAllByOrderId(order.getId());
        for (OrderItem item : items) {
            if (item.getProduct().getStock() < item.getQuantity()) {
                String reason = "재고 부족으로 결제 실패: '" + item.getProductName() + "' 필요 "
                        + item.getQuantity() + "개 / 남은 재고 " + item.getProduct().getStock() + "개";
                order.markPaymentFailed();
                historyRepository.save(new OrderStatusHistory(order, before, OrderStatus.PAYMENT_FAILED, reason));
                paymentRepository.save(new Payment(order, paymentKey, paymentGateway.providerName(), method,
                        order.getTotalAmount(), PaymentStatus.FAILED, null));
                throw ApiException.conflict("OUT_OF_STOCK", reason);
            }
        }

        // 3-b) PG 승인 호출(목 게이트웨이). 거절되면 주문은 PAYMENT_FAILED로 남고 재시도 가능.
        PaymentGateway.PaymentApproval approval;
        try {
            approval = paymentGateway.approve(new PaymentGateway.PaymentApprovalCommand(
                    paymentKey, order.getOrderNo(), order.getTotalAmount(), method));
        } catch (ApiException e) {
            order.markPaymentFailed();
            historyRepository.save(new OrderStatusHistory(order, before, OrderStatus.PAYMENT_FAILED,
                    "PG 승인 거절: " + e.getMessage()));
            paymentRepository.save(new Payment(order, paymentKey, paymentGateway.providerName(), method,
                    order.getTotalAmount(), PaymentStatus.FAILED, null));
            throw e;
        }

        // 3-c) 승인 성공: Payment APPROVED + 주문 PAID + 이력 + 재고 차감 + 장바구니 비우기
        LocalDateTime now = approval.approvedAt() == null ? LocalDateTime.now() : approval.approvedAt();
        Payment payment = paymentRepository.save(new Payment(order, paymentKey, approval.provider(), method,
                order.getTotalAmount(), PaymentStatus.APPROVED, now));
        order.markPaid(paymentKey, now);
        historyRepository.save(new OrderStatusHistory(order, before, OrderStatus.PAID,
                "결제 승인 완료 (" + approval.provider() + ", paymentKey=" + paymentKey + ")"));
        for (OrderItem item : items) {
            item.getProduct().decreaseStock(item.getQuantity());
        }
        cartItemRepository.deleteAllByMemberId(memberId);
        orderRepository.flush();

        return new PaymentDtos.PaymentConfirmResponse(
                orderService.toResponse(order), PaymentDtos.PaymentResponse.from(payment), false);
    }
}
