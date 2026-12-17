package com.atlas.shop.review;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductReviewRepository extends JpaRepository<ProductReview, Long> {

    boolean existsByProductIdAndMemberId(Long productId, Long memberId);

    Optional<ProductReview> findByProductIdAndMemberId(Long productId, Long memberId);

    /** [공지 고정글] 과 동일한 역할: 베스트(is_best=1)이면서 신고/숨김되지 않은 리뷰만 상단에 따로 보여 준다. */
    @Query("""
            select r from ProductReview r
              join fetch r.member m
              join fetch r.product p
             where r.product.id = :productId
               and r.best = true
               and r.hidden = false
               and r.reported = false
             order by r.createdAt desc, r.id desc
            """)
    List<ProductReview> findBestList(@Param("productId") Long productId);

    /** [공지 일반 목록] 대응: 베스트가 아닌 일반 리뷰 + 스팸 필터(hidden/reported 제외) + 키워드 검색 + 페이징. */
    @Query(value = """
            select r from ProductReview r
              join r.member m
             where r.product.id = :productId
               and r.best = false
               and r.hidden = false
               and r.reported = false
               and (:keyword is null or :keyword = ''
                    or lower(r.content) like lower(concat('%', :keyword, '%'))
                    or lower(m.name) like lower(concat('%', :keyword, '%')))
            """,
            countQuery = """
            select count(r) from ProductReview r
              join r.member m
             where r.product.id = :productId
               and r.best = false
               and r.hidden = false
               and r.reported = false
               and (:keyword is null or :keyword = ''
                    or lower(r.content) like lower(concat('%', :keyword, '%'))
                    or lower(m.name) like lower(concat('%', :keyword, '%')))
            """)
    Page<ProductReview> searchGeneral(@Param("productId") Long productId,
                                      @Param("keyword") String keyword,
                                      Pageable pageable);

    /** 스팸 필터를 적용한 전체(베스트 포함) 평균 별점. */
    @Query("""
            select avg(r.rating) from ProductReview r
             where r.product.id = :productId
               and r.hidden = false
               and r.reported = false
            """)
    Double averageRating(@Param("productId") Long productId);

    @Query("""
            select count(r) from ProductReview r
             where r.product.id = :productId
               and r.hidden = false
               and r.reported = false
            """)
    long countVisible(@Param("productId") Long productId);

    @Query("""
            select r from ProductReview r
              join fetch r.member
              join fetch r.product
             where r.id = :id
            """)
    Optional<ProductReview> findDetailById(@Param("id") Long id);

    @Query("""
            select r from ProductReview r
              join fetch r.member
              join fetch r.product
             where r.id = :id
            """)
    Optional<ProductReview> findWithMemberAndProduct(@Param("id") Long id);

    @Query("""
            select r from ProductReview r
              join fetch r.member
              join fetch r.product p
             where r.product.id = :productId
               and r.hidden = false
               and r.reported = false
             order by r.createdAt desc, r.id desc
            """)
    List<ProductReview> findRecentVisible(@Param("productId") Long productId, Pageable pageable);
}
