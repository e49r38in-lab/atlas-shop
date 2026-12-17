package com.atlas.shop.api;

import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.member.Member;
import com.atlas.shop.review.ReviewDtos;
import com.atlas.shop.review.ReviewService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 리뷰 REST API. MovieBox NoticeController의 7개 액션(목록/상세/작성폼/작성/수정폼/수정/삭제)을
 * REST 관례에 맞춰 대응시켰다.
 *  GET    /api/products/{productId}/reviews  <- 공지 목록 (+ page, keyword, sort)
 *  POST   /api/products/{productId}/reviews  <- 공지 작성(writeOk)
 *  GET    /api/reviews/{id}                  <- 공지 상세(조회수 +1)
 *  PUT    /api/reviews/{id}                  <- 공지 수정(editOk)
 *  DELETE /api/reviews/{id}                  <- 공지 삭제(deleteOk)
 */
@RestController
@RequestMapping("/api")
public class ReviewApiController {

    private final ReviewService reviewService;
    private final SessionMemberResolver sessionMemberResolver;

    public ReviewApiController(ReviewService reviewService, SessionMemberResolver sessionMemberResolver) {
        this.reviewService = reviewService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    @GetMapping("/products/{productId}/reviews")
    public ReviewDtos.ReviewListResponse list(@PathVariable Long productId,
                                              @RequestParam(defaultValue = "1") int page,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false, defaultValue = "recent") String sort) {
        return reviewService.list(productId, page, keyword, sort);
    }

    @PostMapping("/products/{productId}/reviews")
    public ResponseEntity<ReviewDtos.ReviewResponse> create(@PathVariable Long productId,
                                                            @Valid @RequestBody ReviewDtos.ReviewCreateRequest request,
                                                            HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        ReviewDtos.ReviewResponse created = reviewService.create(member.getId(), productId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/reviews/{id}")
    public ReviewDtos.ReviewResponse detail(@PathVariable Long id) {
        return reviewService.detail(id);
    }

    @PutMapping("/reviews/{id}")
    public ReviewDtos.ReviewResponse update(@PathVariable Long id,
                                            @Valid @RequestBody ReviewDtos.ReviewUpdateRequest request,
                                            HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return reviewService.update(member.getId(), member.isAdmin(), id, request);
    }

    @DeleteMapping("/reviews/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        reviewService.delete(member.getId(), member.isAdmin(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reviews/{id}/like")
    public ReviewDtos.ReviewResponse like(@PathVariable Long id) {
        return reviewService.like(id);
    }

    @PostMapping("/reviews/{id}/report")
    public ReviewDtos.ReviewResponse report(@PathVariable Long id, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return reviewService.report(member.getId(), id);
    }

    // ------------------------- 관리자 전용 -------------------------
    @PatchMapping("/admin/reviews/{id}/best")
    public ReviewDtos.ReviewResponse changeBest(@PathVariable Long id,
                                                @RequestParam boolean value,
                                                HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        return reviewService.changeBest(id, value);
    }

    @PostMapping("/admin/reviews/{id}/hide")
    public ReviewDtos.ReviewResponse hide(@PathVariable Long id, HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        return reviewService.hide(id);
    }

    @PostMapping("/admin/reviews/{id}/restore")
    public ReviewDtos.ReviewResponse restore(@PathVariable Long id, HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        return reviewService.restore(id);
    }
}
