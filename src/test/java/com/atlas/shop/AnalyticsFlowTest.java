package com.atlas.shop;

import com.atlas.shop.analytics.UserBehaviorLog;
import com.atlas.shop.member.Member;
import com.atlas.shop.product.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Behavior Analytics 모듈 검증.
 *  - POST /api/analytics/events : 단건/배치(배열, {events:[...]}), sendBeacon(text/plain), eventType 검증
 *  - GET  /api/analytics/summary: 섹션별 노출 수 · 평균 체류 시간(ms) · 클릭 수 집계
 *  - 상품 상세 Thymeleaf 페이지의 IntersectionObserver + sendBeacon 추적 훅
 */
class AnalyticsFlowTest extends IntegrationTestSupport {

    @Test
    @DisplayName("단건 이벤트 적재: 로그인 회원은 memberId가 채워지고, 비로그인은 null이며, sessionId 누락 시 HTTP 세션 ID로 대체된다")
    void singleEventIngest() throws Exception {
        Member buyer = lightweightMember("analytics-buyer@test.com", "추적구매자");
        Product p = product("추적 상품", 10_000, 5);

        String body = """
                {"sessionId":"sid-single-1","productId":%d,"eventType":"section_impression",
                 "sectionName":"product_summary","metadata":{"page":"/products/%d"}}
                """.formatted(p.getId(), p.getId());

        mockMvc.perform(post("/api/analytics/events")
                        .session(sessionFor(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(1));

        List<UserBehaviorLog> logs = behaviorLogRepository.findAll();
        assertThat(logs).hasSize(1);
        UserBehaviorLog saved = logs.get(0);
        assertThat(saved.getSessionId()).isEqualTo("sid-single-1");
        assertThat(saved.getMemberId()).isEqualTo(buyer.getId());
        assertThat(saved.getProductId()).isEqualTo(p.getId());
        assertThat(saved.getEventType()).isEqualTo("section_impression");
        assertThat(saved.getSectionName()).isEqualTo("product_summary");
        assertThat(saved.getDwellMs()).isNull();
        assertThat(saved.getMetadataJson()).contains("\"page\"");
        assertThat(saved.getCreatedAt()).isNotNull();

        // 비로그인: memberId null + sessionId 누락 시 서버가 발급한 HTTP 세션 ID로 대체
        body = """
                {"productId":%d,"eventType":"click_event","sectionName":"product_reviews",
                 "metadata":{"page":"/products/%d","target":"view_all_reviews"}}
                """.formatted(p.getId(), p.getId());
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(1));

        List<UserBehaviorLog> all = behaviorLogRepository.findAll();
        assertThat(all).hasSize(2);
        UserBehaviorLog anonymous = all.stream()
                .filter(l -> "click_event".equals(l.getEventType())).findFirst().orElseThrow();
        assertThat(anonymous.getMemberId()).isNull();
        assertThat(anonymous.getSessionId()).isNotBlank();
        assertThat(anonymous.getSessionId()).isNotEqualTo("sid-single-1");
    }

    @Test
    @DisplayName("배치 이벤트 적재: JSON 배열과 {events:[...]} 래퍼 모두 한 트랜잭션으로 저장된다")
    void batchEventIngest() throws Exception {
        Product p = product("배치 상품", 20_000, 5);

        String arrayBody = """
                [
                  {"sessionId":"sid-batch","productId":%d,"eventType":"section_impression","sectionName":"product_summary"},
                  {"sessionId":"sid-batch","productId":%d,"eventType":"section_dwell_time","sectionName":"product_summary","dwellMs":1500},
                  {"sessionId":"sid-batch","productId":%d,"eventType":"click_event","sectionName":"purchase_actions","metadata":{"target":"add_to_cart"}}
                ]
                """.formatted(p.getId(), p.getId(), p.getId());
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(arrayBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(3));

        String wrapperBody = """
                {"events":[
                  {"sessionId":"sid-wrap","productId":%d,"eventType":"funnel_step","sectionName":"purchase_actions","metadata":{"step":"add_to_cart"}},
                  {"sessionId":"sid-wrap","eventType":"funnel_step","sectionName":"cart","metadata":{"step":"cart_view"}}
                ]}
                """.formatted(p.getId());
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrapperBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(2));

        List<UserBehaviorLog> logs = behaviorLogRepository.findAll();
        assertThat(logs).hasSize(5);
        UserBehaviorLog dwell = logs.stream()
                .filter(l -> "section_dwell_time".equals(l.getEventType())).findFirst().orElseThrow();
        assertThat(dwell.getDwellMs()).isEqualTo(1500L);
        assertThat(logs.stream().filter(l -> l.getProductId() == null)).hasSize(1);
    }

    @Test
    @DisplayName("sendBeacon(text/plain)으로 전송된 JSON 본문도 그대로 적재된다")
    void sendBeaconTextPlainIsAccepted() throws Exception {
        Product p = product("비콘 상품", 15_000, 5);
        String beaconBody = """
                [{"sessionId":"sid-beacon","productId":%d,"eventType":"section_impression","sectionName":"product_reviews"}]
                """.formatted(p.getId());

        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(beaconBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(1));

        assertThat(behaviorLogRepository.findAll()).hasSize(1);
        assertThat(behaviorLogRepository.findAll().get(0).getSessionId()).isEqualTo("sid-beacon");
    }

    @Test
    @DisplayName("이벤트 검증: 잘못된 eventType, dwellMs 누락/음수, 빈 배치, 100건 초과, 잘못된 JSON은 400으로 거절되고 저장되지 않는다")
    void invalidEventsAreRejected() throws Exception {
        // 허용되지 않은 eventType
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"eventType\":\"page_scroll\",\"sectionName\":\"hero\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_TYPE"));

        // eventType 누락
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"sectionName\":\"hero\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_TYPE"));

        // section_dwell_time 인데 dwellMs 없음
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"eventType\":\"section_dwell_time\",\"sectionName\":\"product_summary\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DWELL_MS_REQUIRED"));

        // 음수 dwellMs
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"eventType\":\"section_dwell_time\",\"sectionName\":\"product_summary\",\"dwellMs\":-5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DWELL_MS"));

        // 빈 배치
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMPTY_EVENTS"));

        // 배치 중 두 번째 이벤트가 잘못되면 전체 거절(부분 저장 없음)
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [
                                  {"sessionId":"s1","eventType":"section_impression","sectionName":"product_summary"},
                                  {"sessionId":"s1","eventType":"unknown_event","sectionName":"product_summary"}
                                ]
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_TYPE"));

        // 100건 초과 배치
        StringBuilder tooMany = new StringBuilder("[");
        for (int i = 0; i < 101; i++) {
            if (i > 0) {
                tooMany.append(',');
            }
            tooMany.append("{\"sessionId\":\"s1\",\"eventType\":\"section_impression\",\"sectionName\":\"product_summary\"}");
        }
        tooMany.append(']');
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tooMany.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOO_MANY_EVENTS"));

        // 잘못된 JSON 본문
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        // 거절된 요청은 하나도 저장되지 않았다
        assertThat(behaviorLogRepository.count()).isZero();
    }

    @Test
    @DisplayName("요약 집계: 상품별 섹션 노출 수 · 평균 체류 시간(ms, 소수 1자리) · 클릭 수를 계산하고, productId 생략 시 전체를 집계한다")
    void summaryAggregatesBySection() throws Exception {
        Product a = product("요약 상품 A", 10_000, 5);
        Product b = product("요약 상품 B", 20_000, 5);

        // 상품 A - product_summary: 노출 2, 체류 1200/800 -> 평균 1000.0, 클릭 1, 퍼널 1
        sendEvent(a, "s1", "section_impression", "product_summary", null);
        sendEvent(a, "s2", "section_impression", "product_summary", null);
        sendEvent(a, "s1", "section_dwell_time", "product_summary", 1200L);
        sendEvent(a, "s2", "section_dwell_time", "product_summary", 800L);
        sendEvent(a, "s1", "click_event", "product_summary", null);
        sendEvent(a, "s1", "funnel_step", "product_summary", null);

        // 상품 A - product_reviews: 노출 1, 체류 500/501 -> 평균 500.5, 클릭 2
        sendEvent(a, "s1", "section_impression", "product_reviews", null);
        sendEvent(a, "s1", "section_dwell_time", "product_reviews", 500L);
        sendEvent(a, "s1", "section_dwell_time", "product_reviews", 501L);
        sendEvent(a, "s1", "click_event", "product_reviews", null);
        sendEvent(a, "s2", "click_event", "product_reviews", null);

        // 상품 A - purchase_actions: 클릭 1만 (노출/체류 없음 -> avgDwellMs 0.0)
        sendEvent(a, "s1", "click_event", "purchase_actions", null);

        // 상품 B - product_summary: 노출 1, 체류 3000
        sendEvent(b, "s3", "section_impression", "product_summary", null);
        sendEvent(b, "s3", "section_dwell_time", "product_summary", 3000L);

        // productId=A: 섹션 3개, 노출 순 -> product_summary, product_reviews, purchase_actions
        mockMvc.perform(get("/api/analytics/summary").param("productId", a.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(a.getId()))
                .andExpect(jsonPath("$.totalEvents").value(12))
                .andExpect(jsonPath("$.totalImpressions").value(3))
                .andExpect(jsonPath("$.totalClicks").value(4))
                .andExpect(jsonPath("$.sections", hasSize(3)))
                .andExpect(jsonPath("$.sections[0].sectionName").value("product_summary"))
                .andExpect(jsonPath("$.sections[0].impressions").value(2))
                .andExpect(jsonPath("$.sections[0].clicks").value(1))
                .andExpect(jsonPath("$.sections[0].dwellSamples").value(2))
                .andExpect(jsonPath("$.sections[0].avgDwellMs").value(1000.0))
                .andExpect(jsonPath("$.sections[1].sectionName").value("product_reviews"))
                .andExpect(jsonPath("$.sections[1].impressions").value(1))
                .andExpect(jsonPath("$.sections[1].clicks").value(2))
                .andExpect(jsonPath("$.sections[1].dwellSamples").value(2))
                .andExpect(jsonPath("$.sections[1].avgDwellMs").value(500.5))
                .andExpect(jsonPath("$.sections[2].sectionName").value("purchase_actions"))
                .andExpect(jsonPath("$.sections[2].impressions").value(0))
                .andExpect(jsonPath("$.sections[2].clicks").value(1))
                .andExpect(jsonPath("$.sections[2].dwellSamples").value(0))
                .andExpect(jsonPath("$.sections[2].avgDwellMs").value(0.0));

        // productId=B: 다른 상품 이벤트는 섞이지 않는다
        mockMvc.perform(get("/api/analytics/summary").param("productId", b.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents").value(2))
                .andExpect(jsonPath("$.sections", hasSize(1)))
                .andExpect(jsonPath("$.sections[0].impressions").value(1))
                .andExpect(jsonPath("$.sections[0].avgDwellMs").value(3000.0));

        // productId 생략: 전체 상품 집계 (product_summary: 노출 3, 체류 1200+800+3000 -> 평균 1666.7)
        mockMvc.perform(get("/api/analytics/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").doesNotExist())
                .andExpect(jsonPath("$.totalEvents").value(14))
                .andExpect(jsonPath("$.sections[0].sectionName").value("product_summary"))
                .andExpect(jsonPath("$.sections[0].impressions").value(3))
                .andExpect(jsonPath("$.sections[0].dwellSamples").value(3))
                .andExpect(jsonPath("$.sections[0].avgDwellMs").value(1666.7));

        // 이벤트가 없는 상품: zeros + 빈 섹션
        mockMvc.perform(get("/api/analytics/summary").param("productId", "999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents").value(0))
                .andExpect(jsonPath("$.sections", hasSize(0)));
    }

    @Test
    @DisplayName("상품 상세 페이지: behavior-tracker.js 훅(data-track-section, sendBeacon/IntersectionObserver)이 렌더링되고, 페이지가 보낸 이벤트가 요약에 반영된다")
    void productDetailPageHooksBehaviorTracker() throws Exception {
        Member buyer = lightweightMember("analytics-page@test.com", "화면추적구매자");
        Product p = product("추적 훅 상품", 30_000, 5);

        // 비로그인 상세 페이지: data-product-id + 추적 섹션 2개(product_summary, product_reviews) + 스크립트
        mockMvc.perform(get("/products/{id}", p.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-product-id=\"" + p.getId() + "\"")))
                .andExpect(content().string(containsString("data-analytics-endpoint=\"/api/analytics/events\"")))
                .andExpect(content().string(containsString("data-track-section=\"product_summary\"")))
                .andExpect(content().string(containsString("data-track-section=\"product_reviews\"")))
                .andExpect(content().string(containsString("data-track-click=\"view_all_reviews\"")))
                .andExpect(content().string(containsString("/js/behavior-tracker.js")));

        // 로그인 회원: 장바구니 폼에 purchase_actions 섹션 + add_to_cart 퍼널 훅
        mockMvc.perform(get("/products/{id}", p.getId()).session(sessionFor(buyer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-track-section=\"purchase_actions\"")))
                .andExpect(content().string(containsString("data-track-funnel=\"add_to_cart\"")))
                .andExpect(content().string(containsString("data-track-click=\"add_to_cart\"")));

        // 트래커 스크립트: IntersectionObserver + navigator.sendBeacon 사용
        mockMvc.perform(get("/js/behavior-tracker.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("IntersectionObserver")))
                .andExpect(content().string(containsString("navigator.sendBeacon")))
                .andExpect(content().string(containsString("section_impression")))
                .andExpect(content().string(containsString("section_dwell_time")))
                .andExpect(content().string(containsString("click_event")))
                .andExpect(content().string(containsString("funnel_step")));

        // 페이지가 보낼 법한 배치(진입 퍼널 + 노출 + 체류 + 클릭)를 전송하면 요약에 그대로 반영된다
        String trackerBatch = """
                [
                  {"sessionId":"sid-page","productId":%d,"eventType":"funnel_step","sectionName":"product_summary","metadata":{"page":"/products/%d","step":"product_view"}},
                  {"sessionId":"sid-page","productId":%d,"eventType":"section_impression","sectionName":"product_summary","metadata":{"page":"/products/%d"}},
                  {"sessionId":"sid-page","productId":%d,"eventType":"section_dwell_time","sectionName":"product_summary","dwellMs":2100,"metadata":{"page":"/products/%d"}},
                  {"sessionId":"sid-page","productId":%d,"eventType":"click_event","sectionName":"purchase_actions","metadata":{"page":"/products/%d","target":"add_to_cart"}}
                ]
                """.formatted(p.getId(), p.getId(), p.getId(), p.getId(), p.getId(), p.getId(), p.getId(), p.getId());
        mockMvc.perform(post("/api/analytics/events")
                        .session(sessionFor(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trackerBatch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(4));

        mockMvc.perform(get("/api/analytics/summary").param("productId", p.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents").value(4))
                .andExpect(jsonPath("$.sections[0].sectionName").value("product_summary"))
                .andExpect(jsonPath("$.sections[0].impressions").value(1))
                .andExpect(jsonPath("$.sections[0].avgDwellMs").value(2100.0))
                .andExpect(jsonPath("$.sections[1].sectionName").value("purchase_actions"))
                .andExpect(jsonPath("$.sections[1].clicks").value(1));
        assertThat(behaviorLogRepository.findAll()).allMatch(l -> buyer.getId().equals(l.getMemberId()));
    }

    private void sendEvent(Product product, String sessionId, String eventType, String sectionName, Long dwellMs)
            throws Exception {
        String dwellJson = dwellMs == null ? "" : ",\"dwellMs\":" + dwellMs;
        String body = """
                {"sessionId":"%s","productId":%d,"eventType":"%s","sectionName":"%s"%s}
                """.formatted(sessionId, product.getId(), eventType, sectionName, dwellJson);
        mockMvc.perform(post("/api/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }
}
