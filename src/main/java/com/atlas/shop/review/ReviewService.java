package com.atlas.shop.review;

import com.atlas.shop.common.ApiException;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.order.OrderItemRepository;
import com.atlas.shop.order.OrderStatus;
import com.atlas.shop.product.Product;
import com.atlas.shop.product.ProductService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 리뷰 서비스. MovieBox 공지사항 템플릿(NoticeController -> NoticeService -> NoticeDAO)의
 * 메서드 구성을 그대로 리뷰에 맞게 옮겼다.
 *  - getReviewList(keyword, page)      <- getNoticeList
 *  - getReviewCount(keyword)           <- getNoticeCount
 *  - getReviewDetail(id)               <- getNoticeDetail (조회수 증가)
 *  - getBestReviewList()               <- getPinnedNoticeList
 *  - registerReview / updateReview / deleteReview <- insert/update/deleteNotice
 */
@Service
public class ReviewService {

    public static final int PAGE_SIZE = 10;

    private final ProductReviewRepository reviewRepository;
    private final ProductService productService;
    private final MemberRepository memberRepository;
    private final OrderItemRepository orderItemRepository;

    public ReviewService(ProductReviewRepository reviewRepository, ProductService productService,
                         MemberRepository memberRepository, OrderItemRepository orderItemRepository) {
        this.reviewRepository = reviewRepository;
        this.productService = productService;
        this.memberRepository = memberRepository;
        this.orderItemRepository = orderItemRepository;
    }

    // ---------------------------------------------------------------
    // 목록 조회 (공지 목록 템플릿)
    // ---------------------------------------------------------------
    @Transactional(readOnly = true)
    public ReviewDtos.ReviewListResponse list(Long productId, int page, String keyword, String sort) {
        Product product = productService.getEntity(productId);
        int safePage = Math.max(page, 1);
        String normalizedKeyword = (keyword == null || keyword.isBlank()) ? null : keyword.trim();
        String normalizedSort = normalizeSort(sort);

        Pageable pageable = PageRequest.of(safePage - 1, PAGE_SIZE, sortOf(normalizedSort));
        Page<ProductReview> result = reviewRepository.searchGeneral(productId, normalizedKeyword, pageable);

        List<ReviewDtos.ReviewResponse> bestList = reviewRepository.findBestList(productId).stream()
                .map(ReviewDtos.ReviewResponse::from).toList();
        List<ReviewDtos.ReviewResponse> reviewList = result.getContent().stream()
                .map(ReviewDtos.ReviewResponse::from).toList();

        int totalPages = (int) Math.ceil((double) result.getTotalElements() / PAGE_SIZE);
        Double avg = reviewRepository.averageRating(productId);
        double averageRating = avg == null ? 0.0 : Math.round(avg * 10.0) / 10.0;
        long visibleCount = reviewRepository.countVisible(productId);

        return new ReviewDtos.ReviewListResponse(
                product.getId(), product.getName(), safePage, PAGE_SIZE, result.getTotalElements(),
                totalPages, normalizedKeyword, normalizedSort, averageRating, visibleCount, bestList, reviewList);
    }

    @Transactional(readOnly = true)
    public ReviewDtos.ReviewListResponse list(Long productId) {
        return list(productId, 1, null, "recent");
    }

    // ---------------------------------------------------------------
    // 상세 조회 (공지 상세 템플릿: 조회수 먼저 +1 후 조회)
    // ---------------------------------------------------------------
    @Transactional
    public ReviewDtos.ReviewResponse detail(Long reviewId) {
        ProductReview review = reviewRepository.findDetailById(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        if (!review.isVisible()) {
            // 신고되거나 숨김 처리된 리뷰는 일반 사용자에게 노출하지 않는다(스팸 제외 필터).
            throw ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다.");
        }
        review.increaseViewCount();
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional(readOnly = true)
    public ReviewDtos.ReviewResponse get(Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional(readOnly = true)
    public List<ReviewDtos.ReviewResponse> recentVisible(Long productId, int limit) {
        return reviewRepository.findRecentVisible(productId, PageRequest.of(0, limit)).stream()
                .map(ReviewDtos.ReviewResponse::from).toList();
    }

    // ---------------------------------------------------------------
    // 작성 (공지 글쓰기 writeOk 템플릿)
    //  - 구매 검증(buyerVerified): 결제완료(PAID) 주문에 해당 상품이 있어야만 작성 가능
    //  - 1인 1리뷰: (product_id, member_id) UNIQUE
    // ---------------------------------------------------------------
    @Transactional
    public ReviewDtos.ReviewResponse create(Long memberId, Long productId, ReviewDtos.ReviewCreateRequest request) {
        Product product = productService.getEntity(productId);
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> ApiException.unauthorized("LOGIN_REQUIRED", "로그인이 필요합니다."));

        validateRatingAndContent(request.rating(), request.content());

        boolean bought = orderItemRepository.countPaidPurchaseOfProduct(memberId, productId, OrderStatus.PAID) > 0;
        if (!bought) {
            throw ApiException.forbidden("REVIEW_BUYER_ONLY",
                    "해당 상품을 결제완료(구매)한 회원만 리뷰를 작성할 수 있습니다.");
        }
        if (reviewRepository.existsByProductIdAndMemberId(productId, memberId)) {
            throw ApiException.conflict("REVIEW_ALREADY_EXISTS", "이미 이 상품에 리뷰를 작성했습니다. 수정으로 변경해 주세요.");
        }

        ProductReview review = new ProductReview(
                product, member, request.rating(), request.content().trim(),
                trimToNull(request.photoFilename()), trimToNull(request.photoRealname()), true);
        return ReviewDtos.ReviewResponse.from(reviewRepository.save(review));
    }

    // ---------------------------------------------------------------
    // 수정 (공지 수정 editOk 템플릿) - 작성자 본인 또는 관리자만
    // ---------------------------------------------------------------
    @Transactional
    public ReviewDtos.ReviewResponse update(Long actorId, boolean admin, Long reviewId,
                                            ReviewDtos.ReviewUpdateRequest request) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        if (!admin && !review.getMember().getId().equals(actorId)) {
            throw ApiException.forbidden("REVIEW_NOT_AUTHOR", "작성자 본인만 리뷰를 수정할 수 있습니다.");
        }
        validateRatingAndContent(request.rating(), request.content());
        review.edit(request.rating(), request.content().trim(),
                trimToNull(request.photoFilename()), trimToNull(request.photoRealname()));
        return ReviewDtos.ReviewResponse.from(review);
    }

    // ---------------------------------------------------------------
    // 삭제 (공지 삭제 deleteOk 템플릿) - 작성자 본인 또는 관리자만
    // ---------------------------------------------------------------
    @Transactional
    public void delete(Long actorId, boolean admin, Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        if (!admin && !review.getMember().getId().equals(actorId)) {
            throw ApiException.forbidden("REVIEW_NOT_AUTHOR", "작성자 본인만 리뷰를 삭제할 수 있습니다.");
        }
        reviewRepository.delete(review);
    }

    @Transactional
    public void deleteByAdmin(Long reviewId) {
        ProductReview review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        reviewRepository.delete(review);
    }

    // ---------------------------------------------------------------
    // 신고/좋아요/관리자 처리
    // ---------------------------------------------------------------
    @Transactional
    public ReviewDtos.ReviewResponse report(Long memberId, Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        if (review.getMember().getId().equals(memberId)) {
            throw ApiException.badRequest("CANNOT_REPORT_OWN_REVIEW", "본인 리뷰는 신고할 수 없습니다.");
        }
        // 신고되는 즉시 공개 목록/상세에서 제외한다(spam exclusion filter).
        review.markReported();
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional
    public ReviewDtos.ReviewResponse like(Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        if (!review.isVisible()) {
            throw ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다.");
        }
        review.increaseLikeCount();
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional
    public ReviewDtos.ReviewResponse changeBest(Long reviewId, boolean best) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        review.changeBest(best);
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional
    public ReviewDtos.ReviewResponse hide(Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        review.changeHidden(true);
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional
    public ReviewDtos.ReviewResponse restore(Long reviewId) {
        ProductReview review = reviewRepository.findWithMemberAndProduct(reviewId)
                .orElseThrow(() -> ApiException.notFound("REVIEW_NOT_FOUND", "리뷰를 찾을 수 없습니다."));
        review.changeHidden(false);
        review.changeReported(false);
        return ReviewDtos.ReviewResponse.from(review);
    }

    @Transactional(readOnly = true)
    public boolean canWrite(Long memberId, Long productId) {
        if (memberId == null) {
            return false;
        }
        boolean bought = orderItemRepository.countPaidPurchaseOfProduct(memberId, productId, OrderStatus.PAID) > 0;
        return bought && !reviewRepository.existsByProductIdAndMemberId(productId, memberId);
    }

    // ---------------------------------------------------------------
    // 내부 헬퍼
    // ---------------------------------------------------------------
    private void validateRatingAndContent(Integer rating, String content) {
        if (rating == null || rating < 1 || rating > 5) {
            throw ApiException.badRequest("INVALID_RATING", "별점은 1~5 사이여야 합니다.");
        }
        if (content == null || content.isBlank()) {
            throw ApiException.badRequest("CONTENT_REQUIRED", "리뷰 내용을 입력해 주세요.");
        }
        if (content.length() > 1000) {
            throw ApiException.badRequest("CONTENT_TOO_LONG", "리뷰 내용은 1000자 이하여야 합니다.");
        }
    }

    private String normalizeSort(String sort) {
        if (sort == null || sort.isBlank()) {
            return "recent";
        }
        String normalized = sort.trim().toLowerCase();
        if (!normalized.equals("recent") && !normalized.equals("rating") && !normalized.equals("likes")) {
            throw ApiException.badRequest("INVALID_SORT", "정렬 기준은 recent, rating, likes 중 하나여야 합니다.");
        }
        return normalized;
    }

    private Sort sortOf(String sort) {
        return switch (sort) {
            case "rating" -> Sort.by(Sort.Direction.DESC, "rating").and(Sort.by(Sort.Direction.DESC, "id"));
            case "likes" -> Sort.by(Sort.Direction.DESC, "likeCount").and(Sort.by(Sort.Direction.DESC, "id"));
            default -> Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));
        };
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
