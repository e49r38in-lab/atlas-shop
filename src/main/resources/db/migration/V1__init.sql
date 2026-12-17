-- atlas-shop 스키마 V1 (Flyway)
-- 실행: 애플리케이션 기동 시 운영 프로필(prod)에서 자동 적용된다.
--   spring.flyway.enabled=true, spring.jpa.hibernate.ddl-auto=validate
-- 수동 적용(운영 DB 준비/복구): mysql -h ... -u ... -p atlas_shop < 이 파일 내용
-- 문자셋 utf8mb4 / InnoDB / 시간 DATETIME (Asia/Seoul 기준으로 저장)

-- 출처: docs/mysql-schema.sql (2026-12-16 작성) → Flyway V1 으로 이관 (2026-12-17)
-- JPA 엔티티와 1:1 대응. 스키마를 바꿀 때는 기존 파일을 고치지 말고 V2__*.sql 을 추가한다.


-- 1. 회원 (Drive ShoppingMall의 users 테이블을 확장: role 추가, password -> BCrypt 해시)
CREATE TABLE IF NOT EXISTS member (
    member_id     BIGINT       NOT NULL AUTO_INCREMENT,
    email         VARCHAR(100) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    name          VARCHAR(50)  NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'MEMBER',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (member_id),
    UNIQUE KEY uk_member_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 2. 상품 (ShoppingMall Product 엔티티 확장: stock/description/category/image_url/timestamps)
CREATE TABLE IF NOT EXISTS product (
    product_id  BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(120) NOT NULL,
    price       BIGINT       NOT NULL,
    description VARCHAR(2000),
    category    VARCHAR(50),
    stock       INT          NOT NULL DEFAULT 0,
    image_url   VARCHAR(500),
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 3. 상품 리뷰 (MovieBox notice 템플릿을 리뷰로 옮긴 테이블)
--    notice.notice_id -> review_id, title/content/writer/filename/filerealname/is_pinned/view_count
--    + 신규: rating(1~5), buyer_verified, like_count, reported, hidden
--    + UNIQUE(product_id, member_id) : 1인 1리뷰
CREATE TABLE IF NOT EXISTS product_review (
    review_id      BIGINT       NOT NULL AUTO_INCREMENT,
    product_id     BIGINT       NOT NULL,
    member_id      BIGINT       NOT NULL,
    rating         INT          NOT NULL,
    content        VARCHAR(1000) NOT NULL,
    photo_filename VARCHAR(255),
    photo_realname VARCHAR(255),
    is_best        TINYINT(1)   NOT NULL DEFAULT 0,
    buyer_verified TINYINT(1)   NOT NULL DEFAULT 0,
    view_count     INT          NOT NULL DEFAULT 0,
    like_count     INT          NOT NULL DEFAULT 0,
    reported       TINYINT(1)   NOT NULL DEFAULT 0,
    hidden         TINYINT(1)   NOT NULL DEFAULT 0,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (review_id),
    UNIQUE KEY uk_product_member (product_id, member_id),
    CONSTRAINT fk_review_product FOREIGN KEY (product_id) REFERENCES product (product_id),
    CONSTRAINT fk_review_member  FOREIGN KEY (member_id)  REFERENCES member (member_id),
    CONSTRAINT ck_review_rating  CHECK (rating BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 4. 장바구니 (MovieBox 세션 Map<Integer,Integer> cart를 회원별 DB로 옮긴 것)
CREATE TABLE IF NOT EXISTS cart_items (
    cart_item_id BIGINT   NOT NULL AUTO_INCREMENT,
    member_id    BIGINT   NOT NULL,
    product_id   BIGINT   NOT NULL,
    quantity     INT      NOT NULL,
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (cart_item_id),
    UNIQUE KEY uk_cart_member_product (member_id, product_id),
    CONSTRAINT fk_cart_member  FOREIGN KEY (member_id)  REFERENCES member (member_id),
    CONSTRAINT fk_cart_product FOREIGN KEY (product_id) REFERENCES product (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 5. 주문 (MovieBox store_orders 확장: order_no, status 세분화, idempotency_key, payment_key, version)
CREATE TABLE IF NOT EXISTS orders (
    order_id        BIGINT       NOT NULL AUTO_INCREMENT,
    order_no        VARCHAR(40)  NOT NULL,
    member_id       BIGINT       NOT NULL,
    total_amount    BIGINT       NOT NULL,
    status          VARCHAR(30)  NOT NULL DEFAULT 'PENDING_PAYMENT',
    idempotency_key VARCHAR(100),
    payment_key     VARCHAR(200),
    paid_at         DATETIME,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (order_id),
    UNIQUE KEY uk_orders_order_no (order_no),
    UNIQUE KEY uk_orders_member_idem (member_id, idempotency_key),
    CONSTRAINT fk_orders_member FOREIGN KEY (member_id) REFERENCES member (member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 6. 주문 상품 (MovieBox store_order_items와 동일한 스냅샷 구조 + line_amount)
CREATE TABLE IF NOT EXISTS order_items (
    order_item_id BIGINT       NOT NULL AUTO_INCREMENT,
    order_id      BIGINT       NOT NULL,
    product_id    BIGINT       NOT NULL,
    product_name  VARCHAR(120) NOT NULL,
    unit_price    BIGINT       NOT NULL,
    quantity      INT          NOT NULL,
    line_amount   BIGINT       NOT NULL,
    PRIMARY KEY (order_item_id),
    CONSTRAINT fk_order_items_order   FOREIGN KEY (order_id)   REFERENCES orders (order_id),
    CONSTRAINT fk_order_items_product FOREIGN KEY (product_id) REFERENCES product (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 7. 주문 상태 이력 (신규: 모든 상태 전이/실패 사유 기록)
CREATE TABLE IF NOT EXISTS order_status_history (
    history_id  BIGINT       NOT NULL AUTO_INCREMENT,
    order_id    BIGINT       NOT NULL,
    from_status VARCHAR(30),
    to_status   VARCHAR(30)  NOT NULL,
    reason      VARCHAR(255),
    changed_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (history_id),
    CONSTRAINT fk_history_order FOREIGN KEY (order_id) REFERENCES orders (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 8. 결제 시도 (신규: paymentKey 단위 멱등성/승인·실패 기록)
CREATE TABLE IF NOT EXISTS payments (
    payment_id  BIGINT       NOT NULL AUTO_INCREMENT,
    order_id    BIGINT       NOT NULL,
    payment_key VARCHAR(200) NOT NULL,
    provider    VARCHAR(30)  NOT NULL,
    method      VARCHAR(30)  NOT NULL,
    amount      BIGINT       NOT NULL,
    status      VARCHAR(20)  NOT NULL,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    approved_at DATETIME,
    PRIMARY KEY (payment_id),
    UNIQUE KEY uk_payments_payment_key (payment_key),
    CONSTRAINT fk_payments_order FOREIGN KEY (order_id) REFERENCES orders (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 9. 사용자 행동 로그 (Behavior Analytics: 섹션 노출/체류시간/클릭/퍼널 이벤트 적재)
--    - 상품 상세 화면의 behavior-tracker.js 가 sendBeacon 으로 보낸 이벤트를 append-only 로 저장
--    - member_id(비로그인 NULL) / product_id(NULL 가능)는 고빈도 쓰기 로그가 상품·회원 삭제를 막지 않도록
--      FK 제약 없이 값만 보관한다.
--    - event_type: section_impression / section_dwell_time / click_event / funnel_step
CREATE TABLE IF NOT EXISTS user_behavior_logs (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    session_id    VARCHAR(100)  NOT NULL,
    member_id     BIGINT        NULL,
    product_id    BIGINT        NULL,
    event_type    VARCHAR(40)   NOT NULL,
    section_name  VARCHAR(80)   NULL,
    dwell_ms      BIGINT        NULL,
    metadata_json VARCHAR(2000) NULL,
    created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ubl_product_created (product_id, created_at),
    KEY idx_ubl_product_event_section (product_id, event_type, section_name),
    KEY idx_ubl_session_created (session_id, created_at),
    KEY idx_ubl_event_type (event_type),
    CONSTRAINT ck_ubl_event_type CHECK (event_type IN ('section_impression', 'section_dwell_time', 'click_event', 'funnel_step')),
    CONSTRAINT ck_ubl_dwell_ms CHECK (dwell_ms IS NULL OR dwell_ms >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
