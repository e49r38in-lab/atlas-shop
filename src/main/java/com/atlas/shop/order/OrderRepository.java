package com.atlas.shop.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    @Query("""
            select o from Order o
              join fetch o.member
             where o.id = :id
            """)
    Optional<Order> findDetailById(@Param("id") Long id);

    @Query("""
            select o from Order o
              join fetch o.member
             where o.member.id = :memberId
             order by o.id desc
            """)
    List<Order> findAllByMemberId(@Param("memberId") Long memberId);

    @Query("""
            select o from Order o
              join fetch o.member
             where o.member.id = :memberId and o.idempotencyKey = :idempotencyKey
            """)
    Optional<Order> findByMemberIdAndIdempotencyKey(@Param("memberId") Long memberId,
                                                    @Param("idempotencyKey") String idempotencyKey);
}
