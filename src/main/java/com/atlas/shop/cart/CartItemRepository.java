package com.atlas.shop.cart;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    @Query("""
            select c from CartItem c
              join fetch c.product
             where c.member.id = :memberId
             order by c.id asc
            """)
    List<CartItem> findAllByMemberIdWithProduct(@Param("memberId") Long memberId);

    @Query("""
            select c from CartItem c
              join fetch c.product
             where c.id = :id
            """)
    Optional<CartItem> findWithProductById(@Param("id") Long id);

    @Query("""
            select c from CartItem c
             where c.member.id = :memberId and c.product.id = :productId
            """)
    Optional<CartItem> findByMemberIdAndProductId(@Param("memberId") Long memberId,
                                                  @Param("productId") Long productId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CartItem c where c.member.id = :memberId")
    void deleteAllByMemberId(@Param("memberId") Long memberId);
}
