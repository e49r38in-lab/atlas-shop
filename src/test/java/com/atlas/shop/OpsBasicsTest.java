package com.atlas.shop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 운영 기본기 계약 테스트.
 * - 모든 응답에 X-Request-Id 가 실리고, 클라이언트가 준 값은 그대로 이어받는다(로그-응답 상관관계).
 * - API 오류 JSON 에 code/message/requestId 가 함께 나간다(내부 예외 메시지는 노출하지 않는다).
 * - 화면 오류는 error.html + 요청 ID 로 렌더된다.
 * - /actuator/health 가 살아 있다(배포 후 업타임 체커가 두드리는 경로).
 */
class OpsBasicsTest extends IntegrationTestSupport {

    @Test
    @DisplayName("모든 응답에 X-Request-Id가 붙고, 클라이언트가 보낸 값은 그대로 이어진다")
    void requestIdPropagation() throws Exception {
        MvcResult generated = mockMvc.perform(get("/products"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andReturn();
        String generatedId = generated.getResponse().getHeader("X-Request-Id");
        assertThat(generatedId).isNotBlank().hasSize(12);

        mockMvc.perform(get("/products").header("X-Request-Id", "interview-demo-0001"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "interview-demo-0001"));
    }

    @Test
    @DisplayName("API 오류 JSON: code/message/requestId 3필드로 통일되고 내부 예외는 숨긴다")
    void apiErrorShape() throws Exception {
        // 비로그인 리뷰 작성 → 401 LOGIN_REQUIRED
        String body = mockMvc.perform(post("/api/products/{id}/reviews", 1L)
                        .contentType("application/json")
                        .content("{\"rating\":5,\"content\":\"좋아요\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.requestId").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Exception").doesNotContain("at com.atlas");
    }

    @Test
    @DisplayName("화면 오류는 error.html 로 렌더되고 화면에 요청 ID가 전달된다")
    void pageErrorShowsRequestId() throws Exception {
        mockMvc.perform(get("/products/999999").header("X-Request-Id", "page-error-check-01"))
                .andExpect(status().isNotFound())
                .andExpect(model().attribute("code", "PRODUCT_NOT_FOUND"))
                .andExpect(model().attribute("requestId", "page-error-check-01"));
    }

    @Test
    @DisplayName("/actuator/health 가 UP (업타임 체커·배포 헬스체크 경로)")
    void actuatorHealth() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
