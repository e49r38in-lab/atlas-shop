package com.atlas.shop.analytics;

import java.util.List;

public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    /** POST /api/analytics/events 응답: 저장된 이벤트 건수. */
    public record IngestResponse(int accepted) {
    }

    /** 섹션별 요약: 노출 수 / 클릭 수 / 체류 샘플 수 / 평균 체류 시간(ms, 소수 1자리). */
    public record SectionSummary(
            String sectionName,
            long impressions,
            long clicks,
            long dwellSamples,
            double avgDwellMs) {
    }

    /** GET /api/analytics/summary 응답. productId가 null이면 전체 상품 집계. */
    public record SummaryResponse(
            Long productId,
            long totalEvents,
            long totalImpressions,
            long totalClicks,
            List<SectionSummary> sections) {
    }
}
