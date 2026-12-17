package com.atlas.shop;

import com.atlas.shop.member.Member;
import com.atlas.shop.product.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Thymeleaf 화면 컨트롤러 테스트: MovieBox 공지사항 템플릿을 옮긴
 * /products/{id}/reviews (목록), /reviews/{id} (상세), .../new (작성폼), POST (작성),
 * /reviews/{id}/edit (수정폼), POST /reviews/{id} (수정), POST /reviews/{id}/delete (삭제).
 */
class ReviewPageTemplateTest extends IntegrationTestSupport {

    @Test
    @DisplayName("공지사항 템플릿 화면 흐름: 목록 -> 작성 -> 상세 -> 수정 -> 신고 -> 삭제")
    void noticeTemplateScreenFlow() throws Exception {
        Member buyer = member("pagebuyer@test.com", "화면구매자");
        Member other = member("pageother@test.com", "화면타인");
        Member admin = admin("pageadmin@test.com");
        Product p = product("화면 테스트 상품", 12_000, 10);
        buyProduct(buyer, p, 1);
        buyProduct(other, p, 1);
        buyProduct(buyer, p, 1); // 같은 상품 추가 구매 (리뷰는 여전히 1건만)
        MockHttpSession buyerSession = sessionFor(buyer);
        MockHttpSession otherSession = sessionFor(other);

        // 목록 화면
        mockMvc.perform(get("/products/{id}/reviews", p.getId()).session(buyerSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("화면 테스트 상품 리뷰")))
                .andExpect(content().string(containsString("전체 리뷰")))
                .andExpect(content().string(containsString("리뷰 작성")));

        // 작성 폼
        mockMvc.perform(get("/products/{id}/reviews/new", p.getId()).session(buyerSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("리뷰 작성")));

        // 작성 처리 (NoticeWriteOk) -> 목록으로 redirect
        mockMvc.perform(post("/products/{id}/reviews", p.getId()).session(buyerSession)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("rating", "5")
                        .param("content", "폼으로 등록한 리뷰입니다")
                        .param("photoFilename", "form.jpg"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products/" + p.getId() + "/reviews"));
        Long reviewId = reviewRepository.findByProductIdAndMemberId(p.getId(), buyer.getId()).orElseThrow().getId();

        // 목록에 노출
        mockMvc.perform(get("/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("폼으로 등록한 리뷰입니다")))
                .andExpect(content().string(containsString("구매확정")));

        // 상세 (NoticeDetail) + 조회수 증가
        mockMvc.perform(get("/reviews/{id}", reviewId).session(otherSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("폼으로 등록한 리뷰입니다")))
                .andExpect(content().string(containsString("신고")));
        assertThat(reviewRepository.findById(reviewId).orElseThrow().getViewCount()).isEqualTo(1);

        // 수정 폼 -> 수정 처리 (NoticeEditOk)
        mockMvc.perform(get("/reviews/{id}/edit", reviewId).session(buyerSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("리뷰 수정")));
        mockMvc.perform(post("/reviews/{id}", reviewId).session(buyerSession)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("rating", "4")
                        .param("content", "폼으로 수정한 리뷰입니다"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/reviews/" + reviewId));
        assertThat(reviewRepository.findById(reviewId).orElseThrow().getContent()).isEqualTo("폼으로 수정한 리뷰입니다");

        // 타인은 수정 폼 접근 시 403 오류 페이지
        mockMvc.perform(get("/reviews/{id}/edit", reviewId).session(otherSession))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("REVIEW_NOT_AUTHOR")));

        // 타인이 신고 -> 목록에서 사라짐, 상세는 404
        mockMvc.perform(post("/reviews/{id}/report", reviewId).session(otherSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products/" + p.getId() + "/reviews"));
        mockMvc.perform(get("/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("폼으로 수정한 리뷰입니다"))));
        mockMvc.perform(get("/reviews/{id}", reviewId))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("REVIEW_NOT_FOUND")));

        // 관리자가 복구 API로 되살리면 다시 노출
        mockMvc.perform(post("/api/admin/reviews/{id}/restore", reviewId).session(sessionFor(admin)))
                .andExpect(status().isOk());

        // 삭제 처리 (NoticeDeleteOk) -> 상품 리뷰 목록으로 redirect
        mockMvc.perform(post("/reviews/{id}/delete", reviewId).session(buyerSession))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/products/" + p.getId() + "/reviews"));
        assertThat(reviewRepository.count()).isZero();
    }

    @Test
    @DisplayName("구매 이력 없는 회원이 작성 폼에 접근하면 403 REVIEW_NOT_ALLOWED, 비로그인은 로그인으로 redirect")
    void writeFormAccessControl() throws Exception {
        Member nonBuyer = member("nobuy@test.com", "미구매");
        Product p = product("접근제어 상품", 5_000, 5);

        mockMvc.perform(get("/products/{id}/reviews/new", p.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/products/{id}/reviews/new", p.getId()).session(sessionFor(nonBuyer)))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("REVIEW_NOT_ALLOWED")));
        mockMvc.perform(get("/products/{id}/reviews", 99999))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("PRODUCT_NOT_FOUND")));
    }
}
