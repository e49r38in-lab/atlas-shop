package com.atlas.shop.review;

import com.atlas.shop.member.Member;
import com.atlas.shop.product.Product;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * 상품 리뷰. MovieBox의 notice 테이블/공지 템플릿 구조를 상품 리뷰에 1:1로 옮긴 엔티티.
 * notice.notice_id       -> product_review.review_id
 * notice.title           -> (리뷰에는 제목 없음, content의 첫 줄을 요약으로 사용)
 * notice.content         -> product_review.content
 * notice.writer          -> product_review.member_id (FK -> member)
 * notice.filename        -> product_review.photo_filename
 * notice.filerealname    -> product_review.photo_realname
 * notice.is_pinned       -> product_review.is_best (베스트 리뷰)
 * notice.view_count      -> product_review.view_count
 * notice.created_at/updated_at -> product_review.created_at/updated_at
 */
@Entity
@Table(name = "product_review",
        uniqueConstraints = @UniqueConstraint(name = "uk_product_member", columnNames = {"product_id", "member_id"}))
public class ProductReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "review_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @Column(nullable = false)
    private int rating;

    @Column(nullable = false, length = 1000)
    private String content;

    @Column(name = "photo_filename", length = 255)
    private String photoFilename;

    @Column(name = "photo_realname", length = 255)
    private String photoRealname;

    @Column(name = "is_best", nullable = false)
    private boolean best;

    @Column(name = "buyer_verified", nullable = false)
    private boolean buyerVerified;

    @Column(name = "view_count", nullable = false)
    private int viewCount;

    @Column(name = "like_count", nullable = false)
    private int likeCount;

    @Column(nullable = false)
    private boolean reported;

    @Column(nullable = false)
    private boolean hidden;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected ProductReview() {
    }

    public ProductReview(Product product, Member member, int rating, String content,
                         String photoFilename, String photoRealname, boolean buyerVerified) {
        this.product = product;
        this.member = member;
        this.rating = rating;
        this.content = content;
        this.photoFilename = photoFilename;
        this.photoRealname = photoRealname;
        this.buyerVerified = buyerVerified;
        this.best = false;
        this.viewCount = 0;
        this.likeCount = 0;
        this.reported = false;
        this.hidden = false;
    }

    public void edit(int rating, String content, String photoFilename, String photoRealname) {
        this.rating = rating;
        this.content = content;
        this.photoFilename = photoFilename;
        this.photoRealname = photoRealname;
    }

    public void increaseViewCount() {
        this.viewCount++;
    }

    public void increaseLikeCount() {
        this.likeCount++;
    }

    public void markReported() {
        this.reported = true;
    }

    public void changeReported(boolean reported) {
        this.reported = reported;
    }

    public void changeHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public void changeBest(boolean best) {
        this.best = best;
    }

    public boolean isVisible() {
        return !hidden && !reported;
    }

    public Long getId() {
        return id;
    }

    public Product getProduct() {
        return product;
    }

    public Member getMember() {
        return member;
    }

    public int getRating() {
        return rating;
    }

    public String getContent() {
        return content;
    }

    public String getPhotoFilename() {
        return photoFilename;
    }

    public String getPhotoRealname() {
        return photoRealname;
    }

    public boolean isBest() {
        return best;
    }

    public boolean isBuyerVerified() {
        return buyerVerified;
    }

    public int getViewCount() {
        return viewCount;
    }

    public int getLikeCount() {
        return likeCount;
    }

    public boolean isReported() {
        return reported;
    }

    public boolean isHidden() {
        return hidden;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
