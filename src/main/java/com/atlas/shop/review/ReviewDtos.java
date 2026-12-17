package com.atlas.shop.review;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class ReviewDtos {

    private ReviewDtos() {
    }

    public record ReviewCreateRequest(
            @NotNull @Min(1) @Max(5) Integer rating,
            @NotBlank @Size(max = 1000) String content,
            @Size(max = 255) String photoFilename,
            @Size(max = 255) String photoRealname) {
    }

    public record ReviewUpdateRequest(
            @NotNull @Min(1) @Max(5) Integer rating,
            @NotBlank @Size(max = 1000) String content,
            @Size(max = 255) String photoFilename,
            @Size(max = 255) String photoRealname) {
    }

    public record ReviewResponse(
            Long reviewId,
            Long productId,
            String productName,
            Long memberId,
            String writerName,
            int rating,
            String content,
            String photoFilename,
            String photoRealname,
            boolean isBest,
            boolean buyerVerified,
            int viewCount,
            int likeCount,
            boolean reported,
            boolean hidden,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {

        public static ReviewResponse from(ProductReview review) {
            return new ReviewResponse(
                    review.getId(),
                    review.getProduct().getId(),
                    review.getProduct().getName(),
                    review.getMember().getId(),
                    review.getMember().getName(),
                    review.getRating(),
                    review.getContent(),
                    review.getPhotoFilename(),
                    review.getPhotoRealname(),
                    review.isBest(),
                    review.isBuyerVerified(),
                    review.getViewCount(),
                    review.getLikeCount(),
                    review.isReported(),
                    review.isHidden(),
                    review.getCreatedAt(),
                    review.getUpdatedAt());
        }
    }

    /** [공지 목록] 응답과 같은 구조: pinned(best)List + general reviewList + page/totalPages/keyword. */
    public record ReviewListResponse(
            Long productId,
            String productName,
            int page,
            int pageSize,
            long totalCount,
            int totalPages,
            String keyword,
            String sort,
            double averageRating,
            long visibleReviewCount,
            List<ReviewResponse> bestList,
            List<ReviewResponse> reviewList) {
    }
}
