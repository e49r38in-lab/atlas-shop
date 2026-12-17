package com.atlas.shop.analytics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 사용자 행동 로그(append-only). 상품 상세 화면의 섹션 노출/체류/클릭/퍼널 이벤트를
 * sendBeacon 으로 받아 가공 없이 적재한다.
 *
 * member_id / product_id 는 FK 제약 없이 값만 보관한다.
 *  - 고빈도 쓰기 로그가 상품/회원 삭제(및 주문 이력)를 막지 않도록,
 *  - 추적 로그 적재가 서비스 테이블의 무결성 규칙과 분리되도록 하기 위함이다.
 */
@Entity
@Table(name = "user_behavior_logs", indexes = {
        @Index(name = "idx_ubl_product_created", columnList = "product_id, created_at"),
        @Index(name = "idx_ubl_product_event_section", columnList = "product_id, event_type, section_name"),
        @Index(name = "idx_ubl_session_created", columnList = "session_id, created_at"),
        @Index(name = "idx_ubl_event_type", columnList = "event_type")
})
public class UserBehaviorLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "session_id", nullable = false, length = 100)
    private String sessionId;

    /** 로그인 회원이면 member_id, 비로그인이면 null. */
    @Column(name = "member_id")
    private Long memberId;

    /** 상품 상세 화면 이벤트면 product_id, 아니면 null. */
    @Column(name = "product_id")
    private Long productId;

    /** BehaviorEventType.code() 값 (section_impression / section_dwell_time / click_event / funnel_step). */
    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "section_name", length = 80)
    private String sectionName;

    /** section_dwell_time 이벤트의 체류 시간(ms). 다른 이벤트는 null 가능. */
    @Column(name = "dwell_ms")
    private Long dwellMs;

    /** 클라이언트가 보낸 메타데이터(JSON 문자열). length 2000. */
    @Column(name = "metadata_json", length = 2000)
    private String metadataJson;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected UserBehaviorLog() {
    }

    public UserBehaviorLog(String sessionId, Long memberId, Long productId, String eventType,
                           String sectionName, Long dwellMs, String metadataJson) {
        this.sessionId = sessionId;
        this.memberId = memberId;
        this.productId = productId;
        this.eventType = eventType;
        this.sectionName = sectionName;
        this.dwellMs = dwellMs;
        this.metadataJson = metadataJson;
    }

    public Long getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public Long getMemberId() {
        return memberId;
    }

    public Long getProductId() {
        return productId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getSectionName() {
        return sectionName;
    }

    public Long getDwellMs() {
        return dwellMs;
    }

    public String getMetadataJson() {
        return metadataJson;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
