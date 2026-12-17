package com.atlas.shop.web;

import com.atlas.shop.common.ApiException;
import com.atlas.shop.common.SessionConst;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.product.ProductDtos;
import com.atlas.shop.product.ProductService;
import com.atlas.shop.review.ReviewDtos;
import com.atlas.shop.review.ReviewService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

/**
 * MovieBox NoticeController(/notice/Notice.do, NoticeDetail.do, NoticeWrite.do, NoticeWriteOk.do,
 * NoticeEdit.do, NoticeEditOk.do, NoticeDeleteOk.do)를 Thymeleaf + Spring MVC로 옮긴 화면 컨트롤러.
 *
 *  GET  /products/{productId}/reviews        <- /notice/Notice.do        (목록: page, keyword, pinnedList, noticeList, totalPages)
 *  GET  /reviews/{id}                        <- /notice/NoticeDetail.do  (상세: 조회수 +1)
 *  GET  /products/{productId}/reviews/new    <- /notice/NoticeWrite.do   (작성 폼)
 *  POST /products/{productId}/reviews        <- /notice/NoticeWriteOk.do (작성 처리)
 *  GET  /reviews/{id}/edit                   <- /notice/NoticeEdit.do    (수정 폼)
 *  POST /reviews/{id}                        <- /notice/NoticeEditOk.do  (수정 처리)
 *  POST /reviews/{id}/delete                 <- /notice/NoticeDeleteOk.do(삭제 처리)
 */
@Controller
public class ReviewPageController {

    private final ReviewService reviewService;
    private final ProductService productService;
    private final MemberRepository memberRepository;

    public ReviewPageController(ReviewService reviewService, ProductService productService,
                                MemberRepository memberRepository) {
        this.reviewService = reviewService;
        this.productService = productService;
        this.memberRepository = memberRepository;
    }

    // 1. 목록 (공지 목록 템플릿: page / keyword / pinnedList / noticeList / totalPages)
    @GetMapping("/products/{productId}/reviews")
    public String list(@PathVariable Long productId,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false, defaultValue = "recent") String sort,
                       HttpSession session, Model model) {
        ProductDtos.ProductResponse product = productService.get(productId);
        ReviewDtos.ReviewListResponse result = reviewService.list(productId, page, keyword, sort);
        Long memberId = memberId(session);

        model.addAttribute("product", product);
        model.addAttribute("pinnedList", result.bestList());     // 공지 고정글 -> 베스트 리뷰
        model.addAttribute("reviewList", result.reviewList());   // 공지 일반 목록 -> 일반 리뷰
        model.addAttribute("page", result.page());
        model.addAttribute("pageSize", result.pageSize());
        model.addAttribute("totalCount", result.totalCount());
        model.addAttribute("totalPages", result.totalPages());
        model.addAttribute("keyword", result.keyword());
        model.addAttribute("sort", result.sort());
        model.addAttribute("averageRating", result.averageRating());
        model.addAttribute("visibleReviewCount", result.visibleReviewCount());
        model.addAttribute("canWrite", reviewService.canWrite(memberId, productId));
        return "review/list";
    }

    // 2. 상세 (공지 상세 템플릿: 조회수 +1)
    @GetMapping("/reviews/{id}")
    public String detail(@PathVariable Long id, HttpSession session, Model model) {
        ReviewDtos.ReviewResponse review = reviewService.detail(id);
        Long memberId = memberId(session);
        boolean admin = isAdmin(session);
        model.addAttribute("review", review);
        model.addAttribute("product", productService.get(review.productId()));
        model.addAttribute("owner", memberId != null && memberId.equals(review.memberId()));
        model.addAttribute("admin", admin);
        return "review/detail";
    }

    // 3. 작성 폼
    @GetMapping("/products/{productId}/reviews/new")
    public String writeForm(@PathVariable Long productId, HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        if (!reviewService.canWrite(memberId, productId)) {
            throw ApiException.forbidden("REVIEW_NOT_ALLOWED",
                    "리뷰는 해당 상품을 결제완료한 회원만 1건 작성할 수 있습니다(이미 작성했다면 수정으로 변경).");
        }
        model.addAttribute("product", productService.get(productId));
        model.addAttribute("formMode", "create");
        model.addAttribute("review", null);
        model.addAttribute("actionUrl", "/products/" + productId + "/reviews");
        return "review/form";
    }

    // 4. 작성 처리 (NoticeWriteOk)
    @PostMapping("/products/{productId}/reviews")
    public String writeOk(@PathVariable Long productId,
                          @RequestParam Integer rating,
                          @RequestParam String content,
                          @RequestParam(required = false) String photoFilename,
                          @RequestParam(required = false) String photoRealname,
                          HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        reviewService.create(memberId, productId,
                new ReviewDtos.ReviewCreateRequest(rating, content, photoFilename, photoRealname));
        return "redirect:/products/" + productId + "/reviews";
    }

    // 5. 수정 폼
    @GetMapping("/reviews/{id}/edit")
    public String editForm(@PathVariable Long id, HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        ReviewDtos.ReviewResponse review = reviewService.get(id);
        if (!isAdmin(session) && !memberId.equals(review.memberId())) {
            throw ApiException.forbidden("REVIEW_NOT_AUTHOR", "작성자 본인만 리뷰를 수정할 수 있습니다.");
        }
        model.addAttribute("product", productService.get(review.productId()));
        model.addAttribute("formMode", "edit");
        model.addAttribute("review", review);
        model.addAttribute("actionUrl", "/reviews/" + id);
        return "review/form";
    }

    // 6. 수정 처리 (NoticeEditOk)
    @PostMapping("/reviews/{id}")
    public String editOk(@PathVariable Long id,
                         @RequestParam Integer rating,
                         @RequestParam String content,
                         @RequestParam(required = false) String photoFilename,
                         @RequestParam(required = false) String photoRealname,
                         HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        reviewService.update(memberId, isAdmin(session), id,
                new ReviewDtos.ReviewUpdateRequest(rating, content, photoFilename, photoRealname));
        return "redirect:/reviews/" + id;
    }

    // 7. 삭제 처리 (NoticeDeleteOk)
    @PostMapping("/reviews/{id}/delete")
    public String deleteOk(@PathVariable Long id, HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        ReviewDtos.ReviewResponse review = reviewService.get(id);
        Long productId = review.productId();
        reviewService.delete(memberId, isAdmin(session), id);
        return "redirect:/products/" + productId + "/reviews";
    }

    // 8. 신고/좋아요 (스팸 제외 필터 동작 확인용)
    @PostMapping("/reviews/{id}/report")
    public String report(@PathVariable Long id, HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        ReviewDtos.ReviewResponse review = reviewService.get(id);
        reviewService.report(memberId, id);
        return "redirect:/products/" + review.productId() + "/reviews";
    }

    @PostMapping("/reviews/{id}/like")
    public String like(@PathVariable Long id) {
        reviewService.like(id);
        return "redirect:/reviews/" + id;
    }

    private Long memberId(HttpSession session) {
        return (Long) session.getAttribute(SessionConst.LOGIN_MEMBER_ID);
    }

    private boolean isAdmin(HttpSession session) {
        Long id = memberId(session);
        if (id == null) {
            return false;
        }
        Member member = memberRepository.findById(id).orElse(null);
        return member != null && member.isAdmin();
    }
}
