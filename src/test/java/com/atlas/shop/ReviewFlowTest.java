package com.atlas.shop;

import com.atlas.shop.member.Member;
import com.atlas.shop.order.OrderDtos;
import com.atlas.shop.payment.PaymentDtos;
import com.atlas.shop.product.Product;
import com.atlas.shop.review.ProductReview;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 리뷰 모듈 테스트: CRUD, buyerVerified(구매자만 작성), 1인 1리뷰, 작성자 권한,
 * reported/hidden 스팸 제외 필터, 페이징/검색/정렬.
 */
class ReviewFlowTest extends IntegrationTestSupport {

    private String createJson(int rating, String content) {
        return "{\"rating\":" + rating + ",\"content\":\"" + content.replace("\"", "\\\"") + "\"}";
    }

    private MvcResult postReview(MockHttpSession session, Long productId, int rating, String content) throws Exception {
        return mockMvc.perform(post("/api/products/{id}/reviews", productId)
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson(rating, content)))
                .andReturn();
    }

    @Test
    @DisplayName("구매확정 회원은 리뷰를 작성하고, 목록·상세(조회수 증가)·수정·삭제할 수 있다")
    void buyerCanCrudReview() throws Exception {
        Member buyer = member("buyer@test.com", "구매자");
        Product p = product("무선 이어폰", 59_000, 10);
        buyProduct(buyer, p, 1);
        MockHttpSession session = loginViaApi("buyer@test.com", "password123");

        MvcResult created = mockMvc.perform(post("/api/products/{id}/reviews", p.getId())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":5,\"content\":\"배송이 빠르고 좋아요\",\"photoFilename\":\"r1.jpg\",\"photoRealname\":\"내사진.jpg\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rating").value(5))
                .andExpect(jsonPath("$.content").value("배송이 빠르고 좋아요"))
                .andExpect(jsonPath("$.buyerVerified").value(true))
                .andExpect(jsonPath("$.photoFilename").value("r1.jpg"))
                .andExpect(jsonPath("$.viewCount").value(0))
                .andExpect(jsonPath("$.isBest").value(false))
                .andReturn();
        Long reviewId = reviewRepository.findByProductIdAndMemberId(p.getId(), buyer.getId()).orElseThrow().getId();

        // 목록 (공지 목록 템플릿: page/totalPages/keyword + pinnedList(bestList) + reviewList)
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(p.getId()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.visibleReviewCount").value(1))
                .andExpect(jsonPath("$.averageRating").value(5.0))
                .andExpect(jsonPath("$.bestList", hasSize(0)))
                .andExpect(jsonPath("$.reviewList", hasSize(1)))
                .andExpect(jsonPath("$.reviewList[0].reviewId").value(reviewId));

        // 상세: 조회할 때마다 viewCount +1 (NoticeService.getNoticeDetail과 동일)
        mockMvc.perform(get("/api/reviews/{id}", reviewId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewCount").value(1));
        mockMvc.perform(get("/api/reviews/{id}", reviewId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewCount").value(2));

        // 수정
        mockMvc.perform(put("/api/reviews/{id}", reviewId)
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":4,\"content\":\"수정된 리뷰입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value(4))
                .andExpect(jsonPath("$.content").value("수정된 리뷰입니다"));

        // 삭제
        mockMvc.perform(delete("/api/reviews/{id}", reviewId).session(session))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0))
                .andExpect(jsonPath("$.averageRating").value(0.0));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("구매(결제완료 PAID) 이력이 없는 회원은 리뷰 작성 403 REVIEW_BUYER_ONLY")
    void nonBuyerCannotCreateReview() throws Exception {
        Member stranger = member("stranger@test.com", "일반인");
        Product p = product("기계식 키보드", 89_000, 5);
        MockHttpSession session = sessionFor(stranger);

        mockMvc.perform(post("/api/products/{id}/reviews", p.getId())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson(5, "사지도 않고 쓰는 리뷰")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REVIEW_BUYER_ONLY"));
    }

    @Test
    @DisplayName("주문만 만들고 결제 전(PENDING_PAYMENT)이면 리뷰 작성 불가, 결제 승인 후에는 작성 가능")
    void pendingOrderIsNotEnoughForBuyerVerified() throws Exception {
        Member buyer = member("pending@test.com", "미결제구매자");
        Product p = product("텀블러", 24_000, 5);
        MockHttpSession session = sessionFor(buyer);

        cartService.addItem(buyer.getId(), p.getId(), 1);
        OrderDtos.OrderCreateResult pending = orderService.createOrder(buyer.getId(), "pending-order");
        assertThat(pending.order().status()).isEqualTo("PENDING_PAYMENT");

        mockMvc.perform(post("/api/products/{id}/reviews", p.getId())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson(5, "아직 결제 전")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REVIEW_BUYER_ONLY"));

        paymentService.confirm(buyer.getId(), new PaymentDtos.PaymentConfirmRequest(
                pending.order().orderId(), "pay_pending_ok", pending.order().totalAmount(), "CARD"));

        mockMvc.perform(post("/api/products/{id}/reviews", p.getId())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson(5, "결제 완료 후 작성")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.buyerVerified").value(true));
    }

    @Test
    @DisplayName("같은 상품에 한 회원은 리뷰를 1건만 작성할 수 있다 (409 REVIEW_ALREADY_EXISTS)")
    void duplicateReviewRejected() throws Exception {
        Member buyer = member("one@test.com", "한건만");
        Product p = product("토트백", 39_000, 5);
        buyProduct(buyer, p, 1);
        MockHttpSession session = sessionFor(buyer);

        assertThat(postReview(session, p.getId(), 5, "첫 리뷰").getResponse().getStatus()).isEqualTo(201);
        mockMvc.perform(post("/api/products/{id}/reviews", p.getId())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson(4, "두 번째 리뷰")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_ALREADY_EXISTS"));
        assertThat(reviewRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("수정/삭제는 작성자 본인 또는 관리자만 가능하고, 비로그인은 401")
    void onlyAuthorOrAdminCanUpdateOrDelete() throws Exception {
        Member author = member("author@test.com", "작성자");
        Member other = member("other@test.com", "타인");
        Member admin = admin("admin@test.com");
        Product p = product("이어폰", 59_000, 10);
        buyProduct(author, p, 1);
        buyProduct(other, p, 1);
        MockHttpSession authorSession = sessionFor(author);
        MockHttpSession otherSession = sessionFor(other);
        MockHttpSession adminSession = sessionFor(admin);

        postReview(authorSession, p.getId(), 5, "작성자 리뷰");
        Long reviewId = reviewRepository.findByProductIdAndMemberId(p.getId(), author.getId()).orElseThrow().getId();

        // 비로그인
        mockMvc.perform(put("/api/reviews/{id}", reviewId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":1,\"content\":\"익명 수정\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));

        // 다른 회원(구매자여도 작성자가 아님)
        mockMvc.perform(put("/api/reviews/{id}", reviewId)
                        .session(otherSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":1,\"content\":\"남의 리뷰 수정\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_AUTHOR"));
        mockMvc.perform(delete("/api/reviews/{id}", reviewId).session(otherSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_AUTHOR"));

        // 관리자는 수정/삭제 가능
        mockMvc.perform(put("/api/reviews/{id}", reviewId)
                        .session(adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":3,\"content\":\"관리자 수정\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("관리자 수정"));
        mockMvc.perform(delete("/api/reviews/{id}", reviewId).session(adminSession))
                .andExpect(status().isNoContent());
        assertThat(reviewRepository.count()).isZero();
    }

    @Test
    @DisplayName("신고(reported)/숨김(hidden) 리뷰는 목록·베스트·상세에서 제외되고, 관리자 복구 시 다시 노출된다")
    void reportedOrHiddenReviewsAreExcluded() throws Exception {
        Product p = product("스팸필터 상품", 10_000, 20);
        Member b1 = member("b1@test.com", "구매자1");
        Member b2 = member("b2@test.com", "구매자2");
        Member b3 = member("b3@test.com", "구매자3");
        Member admin = admin("admin2@test.com");
        for (Member m : new Member[]{b1, b2, b3}) {
            buyProduct(m, p, 1);
        }
        postReview(sessionFor(b1), p.getId(), 5, "정말 좋아요");
        postReview(sessionFor(b2), p.getId(), 1, "별로예요");
        postReview(sessionFor(b3), p.getId(), 3, "무난해요");
        Long r1 = reviewRepository.findByProductIdAndMemberId(p.getId(), b1.getId()).orElseThrow().getId();
        Long r2 = reviewRepository.findByProductIdAndMemberId(p.getId(), b2.getId()).orElseThrow().getId();
        Long r3 = reviewRepository.findByProductIdAndMemberId(p.getId(), b3.getId()).orElseThrow().getId();

        // 관리자가 r1을 베스트로 지정 -> 공지 고정글(pinnedList)처럼 bestList로 분리, 일반 목록에서는 빠짐
        mockMvc.perform(patch("/api/admin/reviews/{id}/best", r1).param("value", "true").session(sessionFor(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isBest").value(true));
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bestList", hasSize(1)))
                .andExpect(jsonPath("$.bestList[0].reviewId").value(r1))
                .andExpect(jsonPath("$.reviewList", hasSize(2)))
                .andExpect(jsonPath("$.visibleReviewCount").value(3))
                .andExpect(jsonPath("$.averageRating").value(3.0));

        // b1이 r3을 신고 -> r3는 즉시 공개 목록/상세에서 제외
        mockMvc.perform(post("/api/reviews/{id}/report", r3).session(sessionFor(b1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reported").value(true));
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bestList", hasSize(1)))
                .andExpect(jsonPath("$.reviewList", hasSize(1)))
                .andExpect(jsonPath("$.reviewList[0].reviewId").value(r2))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.visibleReviewCount").value(2))
                .andExpect(jsonPath("$.averageRating").value(3.0)); // (5 + 1) / 2
        mockMvc.perform(get("/api/reviews/{id}", r3))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_FOUND"));
        // 신고된 글은 상세 조회수도 오르지 않는다
        assertThat(reviewRepository.findById(r3).orElseThrow().getViewCount()).isZero();

        // 본인 리뷰 신고는 400
        mockMvc.perform(post("/api/reviews/{id}/report", r2).session(sessionFor(b2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CANNOT_REPORT_OWN_REVIEW"));

        // 관리자가 베스트 r1 숨김 -> bestList에서도 제외, 평균/공개 수에서도 제외
        mockMvc.perform(post("/api/admin/reviews/{id}/hide", r1).session(sessionFor(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hidden").value(true));
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(jsonPath("$.bestList", hasSize(0)))
                .andExpect(jsonPath("$.reviewList", hasSize(1)))
                .andExpect(jsonPath("$.visibleReviewCount").value(1))
                .andExpect(jsonPath("$.averageRating").value(1.0));
        mockMvc.perform(get("/api/reviews/{id}", r1))
                .andExpect(status().isNotFound());

        // 복구: r1, r3 모두 다시 노출
        mockMvc.perform(post("/api/admin/reviews/{id}/restore", r1).session(sessionFor(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hidden").value(false))
                .andExpect(jsonPath("$.reported").value(false));
        mockMvc.perform(post("/api/admin/reviews/{id}/restore", r3).session(sessionFor(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hidden").value(false))
                .andExpect(jsonPath("$.reported").value(false));
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()))
                .andExpect(jsonPath("$.bestList", hasSize(1)))
                .andExpect(jsonPath("$.reviewList", hasSize(2)))
                .andExpect(jsonPath("$.visibleReviewCount").value(3))
                .andExpect(jsonPath("$.averageRating").value(3.0));
        mockMvc.perform(get("/api/reviews/{id}", r3))
                .andExpect(status().isOk());

        // 관리자 API는 일반 회원에게 403
        mockMvc.perform(post("/api/admin/reviews/{id}/hide", r2).session(sessionFor(b1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMIN_ONLY"));
    }

    @Test
    @DisplayName("목록: 페이지당 10건 페이징, 키워드 검색(내용/작성자), 별점순·도움돼요순 정렬")
    void paginationKeywordSearchAndSort() throws Exception {
        Product p = product("페이징 상품", 5_000, 100);
        // 12명의 구매자 -> 12개 리뷰
        Member firstBuyer = null;
        for (int i = 1; i <= 12; i++) {
            Member m = lightweightMember("p" + i + "@test.com", "구매자" + i);
            if (i == 1) firstBuyer = m;
            buyProduct(m, p, 1);
            String content = (i <= 3) ? ("특별키워드 리뷰 " + i) : ("일반 리뷰 " + i);
            int rating = (i == 5) ? 5 : (i % 5) + 1; // p5가 5점, 나머지 1~5
            int status = postReview(sessionFor(m), p.getId(), rating, content).getResponse().getStatus();
            assertThat(status).isEqualTo(201);
        }

        // 1페이지: 10건, totalPages 2
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewList", hasSize(10)))
                .andExpect(jsonPath("$.totalCount").value(12))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.visibleReviewCount").value(12));
        // 2페이지: 2건
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewList", hasSize(2)))
                .andExpect(jsonPath("$.page").value(2));

        // 키워드 검색: 내용 매칭 3건
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("keyword", "특별키워드"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.reviewList", hasSize(3)))
                .andExpect(jsonPath("$.keyword").value("특별키워드"));
        // 작성자명 검색: "구매자7" 1건
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("keyword", "구매자7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.reviewList[0].writerName").value("구매자7"));

        // 별점순: 첫 항목 rating 5 (p5)
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("sort", "rating"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewList[0].rating").value(5));
        // 기본 최신순: id 내림차순(마지막 작성 p12) -> p12 rating = (12%5)+1 = 3
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("sort", "recent"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewList[0].writerName").value("구매자12"));

        // 도움돼요순: p1 리뷰에 좋아요 2번 -> 최상단
        Long r1 = reviewRepository.findByProductIdAndMemberId(p.getId(), firstBuyer.getId()).orElseThrow().getId();
        mockMvc.perform(post("/api/reviews/{id}/like", r1)).andExpect(status().isOk());
        mockMvc.perform(post("/api/reviews/{id}/like", r1)).andExpect(status().isOk());
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("sort", "likes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewList[0].reviewId").value(r1))
                .andExpect(jsonPath("$.reviewList[0].likeCount").value(2));
    }

    @Test
    @DisplayName("입력 검증: 별점 범위(1~5), 빈 내용, 잘못된 정렬, 없는 상품은 400/404")
    void validationErrors() throws Exception {
        Member buyer = member("v@test.com", "검증");
        Product p = product("검증 상품", 1_000, 5);
        buyProduct(buyer, p, 1);
        MockHttpSession session = sessionFor(buyer);

        mockMvc.perform(post("/api/products/{id}/reviews", p.getId()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(createJson(6, "별점 6")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(post("/api/products/{id}/reviews", p.getId()).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(createJson(1, "   ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/products/{id}/reviews", p.getId()).param("sort", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SORT"));
        mockMvc.perform(get("/api/products/{id}/reviews", 99999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        mockMvc.perform(get("/api/reviews/{id}", 99999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_FOUND"));

        // 존재하지 않는 상품에 대한 악의적 작성 시도 -> 404 (구매검증 전에 상품 확인)
        mockMvc.perform(post("/api/products/{id}/reviews", 99999).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(createJson(5, "없는 상품")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    @DisplayName("리뷰 내용 1000자 초과는 400")
    void contentTooLongRejected() throws Exception {
        Member buyer = member("long@test.com", "긴글");
        Product p = product("긴리뷰 상품", 1_000, 5);
        buyProduct(buyer, p, 1);
        String longContent = "가".repeat(1001);
        mockMvc.perform(post("/api/products/{id}/reviews", p.getId()).session(sessionFor(buyer))
                        .contentType(MediaType.APPLICATION_JSON).content(createJson(5, longContent)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
