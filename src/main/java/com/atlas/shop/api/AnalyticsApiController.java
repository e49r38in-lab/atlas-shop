package com.atlas.shop.api;

import com.atlas.shop.analytics.AnalyticsDtos;
import com.atlas.shop.analytics.AnalyticsService;
import com.atlas.shop.common.ApiException;
import com.atlas.shop.common.SessionMemberResolver;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Behavior Analytics REST API.
 *
 *  POST /api/analytics/events
 *    - 단건 객체, 객체 배열(배치), {"events":[...]} 모두 허용
 *    - application/json  : sendBeacon(new Blob([json], {type:'application/json'})) / fetch
 *    - text/plain        : sendBeacon(url, JSON.stringify(payload)) 처럼 Content-Type이 text/plain 으로
 *                          전송되는 브라우저도 그대로 수용 (본문을 JSON으로 파싱)
 *    - 로그인 회원은 세션에서 memberId를 채우고, 비로그인은 member_id = null 로 저장
 *    - eventType 검증 실패 등 잘못된 이벤트는 400 ApiErrorResponse
 *
 *  GET /api/analytics/summary?productId=...
 *    - 섹션별 노출 수(impressions) · 평균 체류 시간(avgDwellMs) · 클릭 수(clicks)
 *    - productId 생략 시 전체 상품 집계
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsApiController {

    private final AnalyticsService analyticsService;
    private final SessionMemberResolver sessionMemberResolver;
    private final ObjectMapper objectMapper;

    public AnalyticsApiController(AnalyticsService analyticsService,
                                  SessionMemberResolver sessionMemberResolver,
                                  ObjectMapper objectMapper) {
        this.analyticsService = analyticsService;
        this.sessionMemberResolver = sessionMemberResolver;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/events", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AnalyticsDtos.IngestResponse ingest(@RequestBody JsonNode payload, HttpSession session) {
        return analyticsService.ingest(
                sessionMemberResolver.memberId(session).orElse(null), session.getId(), payload);
    }

    /** navigator.sendBeacon(url, string) 은 Content-Type 을 text/plain 으로 보낸다. */
    @PostMapping(value = "/events", consumes = MediaType.TEXT_PLAIN_VALUE)
    public AnalyticsDtos.IngestResponse ingestAsText(@RequestBody(required = false) String rawBody,
                                                     HttpSession session) {
        JsonNode payload;
        try {
            payload = rawBody == null || rawBody.isBlank() ? null : objectMapper.readTree(rawBody);
        } catch (Exception e) {
            throw ApiException.badRequest("INVALID_REQUEST", "요청 본문이 올바른 JSON이 아닙니다.");
        }
        return analyticsService.ingest(
                sessionMemberResolver.memberId(session).orElse(null), session.getId(), payload);
    }

    @GetMapping("/summary")
    public AnalyticsDtos.SummaryResponse summary(@RequestParam(required = false) Long productId) {
        return analyticsService.summary(productId);
    }
}
