package com.atlas.shop.order;

public enum OrderStatus {
    /** 주문 생성 직후, 결제 전 */
    PENDING_PAYMENT,
    /** 서버 금액 검증 실패 또는 PG 승인 거절 */
    PAYMENT_FAILED,
    /** 결제 승인 완료 */
    PAID,
    /** 결제 전 취소 */
    CANCELLED
}
