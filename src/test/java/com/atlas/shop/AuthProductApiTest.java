package com.atlas.shop;

import com.atlas.shop.member.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Drive ShoppingMall의 회원가입/상품 CRUD 뼈대를 계승한 부분 + 세션 인증/관리자 권한 테스트. */
class AuthProductApiTest extends IntegrationTestSupport {

    private static final String PRODUCT_JSON =
            "{\"name\":\"노트북 스탠드\",\"price\":32000,\"description\":\"각도 조절\",\"category\":\"전자\",\"stock\":7,\"imageUrl\":null}";

    @Test
    @DisplayName("회원가입 -> 로그인 -> 내 정보 -> 로그아웃, 중복 이메일 409, 잘못된 비밀번호 401")
    void signupLoginMeLogout() throws Exception {
        mockMvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@test.com\",\"password\":\"password123\",\"name\":\"신규회원\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("new@test.com"))
                .andExpect(jsonPath("$.name").value("신규회원"))
                .andExpect(jsonPath("$.role").value("MEMBER"));

        mockMvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@test.com\",\"password\":\"password123\",\"name\":\"중복\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));

        // 비밀번호는 BCrypt 해시로 저장된다(평문 저장 아님)
        Member saved = memberRepository.findByEmail("new@test.com").orElseThrow();
        org.assertj.core.api.Assertions.assertThat(saved.getPasswordHash()).startsWith("$2");

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@test.com\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        MvcResult login = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@test.com\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MEMBER"))
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("new@test.com"));
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("상품 CRUD: 조회는 공개, 등록/수정/삭제는 관리자만 (비로그인 401, 일반회원 403)")
    void productCrudWithAdminAuthorization() throws Exception {
        Member user = member("user@test.com", "일반회원");
        Member admin = admin("admin3@test.com");
        MockHttpSession userSession = sessionFor(user);
        MockHttpSession adminSession = sessionFor(admin);

        mockMvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON).content(PRODUCT_JSON))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/products").session(userSession).contentType(MediaType.APPLICATION_JSON).content(PRODUCT_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMIN_ONLY"));

        mockMvc.perform(post("/api/products").session(adminSession).contentType(MediaType.APPLICATION_JSON).content(PRODUCT_JSON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("노트북 스탠드"))
                .andExpect(jsonPath("$.price").value(32000));
        Long id = productRepository.findAll().get(0).getId();

        mockMvc.perform(get("/api/products")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("노트북 스탠드"));
        mockMvc.perform(get("/api/products").param("keyword", "스탠드")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].productId").value(id));
        mockMvc.perform(get("/api/products").param("keyword", "없는검색어")).andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/api/products/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(7));

        mockMvc.perform(put("/api/products/{id}", id).session(adminSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"노트북 스탠드 PRO\",\"price\":42000,\"description\":\"업그레이드\",\"category\":\"전자\",\"stock\":3,\"imageUrl\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("노트북 스탠드 PRO"))
                .andExpect(jsonPath("$.price").value(42000))
                .andExpect(jsonPath("$.stock").value(3));

        mockMvc.perform(delete("/api/products/{id}", id).session(userSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/products/{id}", id).session(adminSession))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/products/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }
}
