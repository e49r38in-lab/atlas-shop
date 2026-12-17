package com.atlas.shop.analytics;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UserBehaviorLogRepository extends JpaRepository<UserBehaviorLog, Long> {

    long countByProductId(Long productId);

    /**
     * 섹션별 요약 집계(한 번의 쿼리).
     * 반환 행: [section_name, 노출 수, 클릭 수, 체류 샘플 수, 체류 시간 합계(ms)]
     * productId가 null이면 전체 상품을 대상으로 집계한다.
     * 평균은 정수 나눗셈/DB별 AVG 타입 차이를 피하기 위해 서비스에서 합계/샘플 수로 계산한다.
     */
    @Query("""
            select l.sectionName,
                   sum(case when l.eventType = :impressionType then 1L else 0L end),
                   sum(case when l.eventType = :clickType then 1L else 0L end),
                   sum(case when l.eventType = :dwellType then 1L else 0L end),
                   sum(case when l.eventType = :dwellType then coalesce(l.dwellMs, 0L) else 0L end)
              from UserBehaviorLog l
             where l.sectionName is not null
               and (:productId is null or l.productId = :productId)
             group by l.sectionName
            """)
    List<Object[]> aggregateBySection(@Param("impressionType") String impressionType,
                                      @Param("dwellType") String dwellType,
                                      @Param("clickType") String clickType,
                                      @Param("productId") Long productId);
}
