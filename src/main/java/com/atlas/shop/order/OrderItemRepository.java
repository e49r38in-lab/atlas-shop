package com.atlas.shop.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

    @Query("""
            select oi from OrderItem oi
              join fetch oi.product
             where oi.order.id = :orderId
             order by oi.id asc
            """)
    List<OrderItem> findAllByOrderId(@Param("orderId") Long orderId);

    /**
     * buyerVerified 검증 쿼리: 해당 회원이 해당 상품을 "결제완료(PAID)" 주문으로 산 적이 있는지.
     * MovieBox의 "예매한 회원만 리뷰 작성" 규칙을 Spring Data JPQL로 다시 구현한 것.
     */
    @Query("""
            select count(oi) from OrderItem oi
              join oi.order o
             where o.member.id = :memberId
               and oi.product.id = :productId
               and o.status = :status
            """)
    long countPaidPurchaseOfProduct(@Param("memberId") Long memberId,
                                    @Param("productId") Long productId,
                                    @Param("status") OrderStatus status);
}
