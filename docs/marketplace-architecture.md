# atlas-shop → SAEO Market: 수수료 마켓플레이스 확장 청사진 (Tech Lead 문서)

작성일: 2026-12-16 (Asia/Seoul)
기준 상태: 단일 셀러 데모 — 테이블 **9개(8+1)**, 테스트 **30/30 통과**(이 문서 작성 시점 기준, 현재 저장소는 OpsBasicsTest 4개가 추가되어 34개), 결제는 Mock PG
관련 문서: `SAEO LAB — AI 기술 적용 및 수익화 실행 연구서` §25(매대 경제학 & 자체 마켓플레이스), §23(비사업자 샌드박스·사업 전환 스위치), §17-D(KPI), §21-C(실수령 계산)

> 이 문서는 "지금 코드를 고쳐서 마켓플레이스를 만든다"가 아니라 **어디까지가 지금 가능하고, 무엇을 먼저 갖춰야 수수료를 받을 수 있는지**를 코드·스키마·법 순서로 고정하는 문서입니다. 3단계(Phase 1~3) 각각의 완료 기준과, 실지급(정산) 스위치를 켜기 전 반드시 통과해야 하는 법적 게이트를 함께 둡니다.
>
> 이 문서는 법률·세무 자문이 아닙니다. 금액이 걸린 결정(사업자등록·통신판매업 신고·PG/지급대행 계약·원천징수)은 관할 기관과 세무사 확인을 전제로 합니다.

---

## 0. 한 줄 결론

**Phase 1(단일 셀러, 지금 구조)은 오늘 바로 실결제로 열 수 있고, Phase 3(다중 셀러·수수료)은 코드보다 법이 먼저입니다.** 코드 쪽 준비물은 `seller` 1개 테이블, `order_items`의 수수료 스냅샷 4개 컬럼, 복식부기 `settlement_ledger`, 멱등 지급 상태머신 3개 테이블이면 끝납니다. 반면 법 쪽은 ① 사업자등록 ② 통신판매업(중개) 신고 ③ PG 계약 ④ **지급대행 계약**이 모두 있어야 하며, 이 넷 중 하나라도 없이 "우리 계좌로 받아 셀러에게 나눠 주는" 구조를 만들면 그 순간이 미등록 PG 영업입니다(3년 이하 징역 또는 2천만 원 이하 벌금, §7 참고).

---

## 1. 현재 상태 — 있는 것과 없는 것

### 1-1. 테이블 9개 (8 + 행동로그 1)

| # | 테이블 | 역할 | 다중 셀러 관점에서의 상태 |
|---|---|---|---|
| 1 | `member` | 회원·역할(MEMBER/ADMIN), BCrypt | 판매자 개념 없음. ADMIN = 플랫폼 운영자 |
| 2 | `product` | 상품(가격·재고·카테고리·이미지) | **소유자 컬럼 없음** → 모든 상품이 암묵적으로 1인(SAEO) 소유 |
| 3 | `product_review` | 리뷰(별점·구매확정·신고·숨김), 1인 1리뷰 | 셀러와 무관하게 동작(수정 불필요) |
| 4 | `cart_items` | 회원별 장바구니 | 회원×상품 unique. 다중 셀러 카트는 "한 주문에 여러 셀러"를 허용해야 함 |
| 5 | `orders` | 주문번호·총액·상태·멱등키·낙관락 | 총액 1개. **셀러별 분개 없음** |
| 6 | `order_items` | 상품명·단가·수량·line_amount 스냅샷 | **수수료·셀러 스냅샷 없음** ← 핵심 확장 지점 |
| 7 | `order_status_history` | 상태 전이 이력 | 그대로 재사용 |
| 8 | `payments` | paymentKey 단위 승인·실패 기록 | 그대로 재사용(1주문=1결제) |
| 9 | `user_behavior_logs` | 행동 이벤트 append-only | 그대로 재사용(셀러 필터는 product_id로 파생) |

### 1-2. 이미 확보된 자산 — 다중 셀러에서도 그대로 쓰는 안전장치

이 프로젝트의 가치는 "쇼핑몰을 만들었다"가 아니라 **돈이 걸린 자리에서 이미 지켜 둔 규칙**입니다. 마켓플레이스 확장은 이 규칙을 새 테이블에도 그대로 복제하는 일입니다.

| 자산 | 현재 구현 | 다중 셀러 확장 시 |
|---|---|---|
| 서버 금액 재검증 | 클라이언트 `amount` ≠ `orders.total_amount` → 400 `PAYMENT_AMOUNT_MISMATCH` | 지급 요청 금액도 클라이언트 입력 금지, **원장에서만 산출** |
| 가격 스냅샷 | `order_items.product_name/unit_price/line_amount` | 여기에 **수수료율·수수료액·셀러 지급액·셀러 신원** 스냅샷 추가 |
| 멱등성(주문) | `(member_id, idempotency_key)` UNIQUE | 지급 요청 `idempotency_key` UNIQUE로 동일 패턴 |
| 멱등성(결제) | `paymentKey` UNIQUE, 재요청 시 `idempotentReplay` | 지급도 `provider_payout_id` + 웹훅 이벤트 UNIQUE |
| 상태 이력 | `order_status_history` append-only | `payout_event` append-only(같은 패턴) |
| 낙관적 락 | `orders.version` | `payout_batch.version` + 조건부 UPDATE |

### 1-3. 단일 셀러 하드코딩 지점 (고쳐야 할 7곳)

| # | 위치 | 현재 | 확장 후 |
|---|---|---|---|
| 1 | `Product` 엔티티 | 소유자 필드 없음 | `seller_id` NOT NULL FK + `status` + `commission_override_bps` |
| 2 | `ProductApiController` 상품 CRUD | `ADMIN` 전체 권한 | `ADMIN` 전체 + `SELLER`는 자기 상품만(서비스 계층 검증) |
| 3 | `OrderService.createOrder` | 총액 1개, 셀러 무관 | 셀러별 그룹핑·수수료 스냅샷·`orders`에 셀러 합계 저장 |
| 4 | `PaymentService.confirm` | 승인 후 재고 차감·상태 변경 | 승인 트랜잭션 안에서 **원장 전기(post) 1회** 추가 |
| 5 | `Role` enum | `MEMBER`, `ADMIN` | `SELLER` 추가(단, 권한 판정은 `seller.status`와 함께) |
| 6 | `DataSeeder` | 데모 계정·상품·PAID 주문 1건 | 기본 셀러(SAEO-OWNER-001, 수수료 0%) 시드 + 수수료 10% 셀러 1명(테스트용) |
| 7 | 화면(Thymeleaf) | 단일 판매자 전제 | 상품 상세·주문 확인 화면에 **판매자 신원정보**(전자상거래법 §20②) |

### 1-4. 베이스라인 검증 (이 문서 작성 시점)

- `./gradlew clean test` — **30 tests, 0 failed, BUILD SUCCESSFUL** (2026-12-16 22:49 KST, Temurin 21.0.13.1)
- 클래스별: `ReviewFlowTest` 9 · `OrderPaymentFlowTest` 8 · `AnalyticsFlowTest` 6 · `ShopPageFlowTest` 2 · `ReviewPageTemplateTest` 2 · `AuthProductApiTest` 2 · `AtlasShopApplicationTests` 1
- 로그: `docs/marketplace-baseline-test.log` (이번 실행), `docs/test-run.log` (직전 실행 20:58)
- **이 작업 디렉터리는 git 저장소가 아닙니다**(`git status` 불가). 따라서 "변경 없음"의 근거는 ① `src/` 파일 86개 해시 ② 테스트 재실행 결과 ③ 이번 작업이 `docs/`에 파일 1개를 추가했을 뿐이라는 점입니다.

---

## 2. 목표 아키텍처 — 3단계와 각 단계의 법적 성격

### 2-1. 단계 요약

| | Phase 1 Direct Storefront | Phase 2 Curated Partner Store | Phase 3 Self-serve Marketplace |
|---|---|---|---|
| 판매자 | 나(SAEO) 1명 | 나 + 초대 2~5명 | 누구나(셀프 온보딩) |
| 계약 당사자(소비자와) | 나 | **나**(위탁·직매입) 또는 파트너(중개) | 파트너 |
| 돈의 흐름 | 구매자 → PG → 내 계좌 | 구매자 → PG → 내 계좌 → 파트너에게 **매입대금/도급비** 지급 | 구매자 → PG → **PG가 파트너에게 직접 지급** |
| 우리 수익 | 판매 마진 100% | 매입-판매 차익(마진) | **수수료(take rate)** |
| 법적 지위 | 통신판매업자 | 통신판매업자(+공급계약) | 통신판매중개업자 (+PG 등록 **불필요** 조건 충족 시) |
| 새로 필요한 것 | 사업자등록·통신판매업 신고·PG 계약 | 파트너 계약서·정산 명세 | 통신판매중개 신고·**지급대행 계약**·판매자 KYC·원장 |
| 코드 변경 | `seller_id` 기본값·화면 신원 표시 | 상품별 셀러·수수료 스냅샷·수동 정산 리포트 | 원장·지급 상태머신·웹훅 |

### 2-2. Phase 2를 "수수료"가 아니라 "매입"으로 두는 이유 (중요)

크몽형 수수료 모델은 **우리가 남의 돈을 나눠 주는 구조**입니다. Phase 2에서 파트너에게 돈을 보내는 두 가지 방법은 법적으로 완전히 다릅니다.

| 방식 | 우리 지위 | 파트너에게 주는 돈의 성격 | PG 등록 | 소비자 분쟁 책임 |
|---|---|---|---|---|
| A. 중개 + 우리가 정산 대행 | 통신판매중개업자 + **PG업** | 판매대금 정산액 | **필요** (또는 지급대행 계약) | 중개자 책임 + 고지 의무 |
| B. 위탁/직매입(콘텐츠 라이선스·도급) | 통신판매업자 | **매입대금·도급비·라이선스료** | 불필요 | **전적으로 우리** |

→ **Phase 2는 B로 갑니다.** 우리가 판매자로서 소비자와 계약하고, 파트너에게는 "판매액의 70%"가 아니라 "콘텐츠 사용료 월 정액" 또는 "건당 도급비"를 지급합니다. 이러면 Phase 2에서 PG 등록·지급대행 없이 합법적으로 운영하면서, 재고·CS·환불을 우리가 통제하는 운영 근육을 쌓을 수 있습니다. 반대로 Phase 2에서 "판매액의 30%를 수수료로 뗀다"는 구조를 택하면 그 순간 정산 대행이 되어 §7의 벽에 부딪힙니다.

### 2-3. Phase 3의 합법 조건 (요약 — 상세는 §7)

플랫폼이 정산에 **관여하지 않고** 외부 PG가 정산을 대행하면 전자지급결제대행업(PG) 등록이 필요 없습니다. 금융위원회 2024-06-24 보도설명자료와 법령해석 회신(160862)의 취지를 실무 기준으로 정리하면, 등록 불필요 조건은 세 가지입니다.

1. **정산 결정권이 PG사에 있을 것** (정산 시점·금액을 플랫폼이 결정하지 않음)
2. **자금 흐름이 플랫폼을 경유하지 않을 것** (구매자 → PG → 판매자)
3. **플랫폼 역할이 중개·정보 전달에 한정될 것**

토스페이먼츠의 **지급대행(payouts)** 이 이 조건을 제품으로 구현한 것이고(셀러 등록·KYC·잔액·지급요청·웹훅), 그래서 우리 코드는 **"정산 금액을 계산해서 PG에 지급을 요청"**까지만 하고 **돈을 직접 보관·이체하지 않습니다.** 이 선을 코드 주석과 테스트로 못 박습니다(§4-4 참고).

---

## 3. 스키마 진화 — 9개 → 17개

### 3-1. 변경 요약

| 구분 | 테이블 | 변경 |
|---|---|---|
| 신규 | `seller` | 판매자 마스터(수수료율·상태·신고번호) |
| 신규 | `seller_settlement_account` | 정산계좌·KYC 상태(토스 `refSellerId` 매핑, 계좌 암호화) |
| 신규 | `settlement_ledger` | **복식부기 원장**(append-only, 차변=대변 불변식) |
| 신규 | `payout_batch` | 지급 1건(상태머신·멱등키·승인자) |
| 신규 | `payout_item` | 지급 대상 주문상품 배분(`order_item_id` UNIQUE = 이중지급 차단) |
| 신규 | `payout_event` | 지급 상태 전이 이력(웹훅 포함) |
| 신규 | `refund` | 환불·부분환불(원장 역분개 트리거) |
| 신규 | `webhook_inbox` | PG 웹훅 수신함(이벤트 UNIQUE = 중복 처리 차단) |
| 변경 | `product` | `seller_id`(FK, NOT NULL), `status`, `commission_override_bps` |
| 변경 | `order_items` | `seller_id`, `seller_name_snapshot`, `seller_mail_order_no_snapshot`, `commission_rate_bps`, `commission_amount`, `commission_vat_amount`, `seller_payable_amount` |
| 변경 | `orders` | `platform_fee_amount`, `commission_vat_amount`, `seller_payable_total`, `settlement_eligible_at` |

**합계: 기존 9 + 신규 8 = 17개.** (`commission_policy` 이력 테이블은 Phase 3.1 선택 사항 — 수수료율 변경 이력을 별도 보관해야 할 때 추가. Phase 3에서는 `seller.commission_rate_bps` + `order_items` 스냅샷으로 충분합니다.)

### 3-2. 신규 1~2: `seller`, `seller_settlement_account`

```sql
CREATE TABLE IF NOT EXISTS seller (
    seller_id                 BIGINT       NOT NULL AUTO_INCREMENT,
    member_id                 BIGINT       NULL COMMENT 'Phase 3 셀프 온보딩 계정 연결. Phase 1~2는 NULL(운영자 등록)',
    seller_no                 VARCHAR(30)  NOT NULL COMMENT 'SAEO-OWNER-001, SAEO-P-002 …',
    display_name              VARCHAR(80)  NOT NULL COMMENT '구매자에게 표시되는 상호/활동명',
    seller_type               VARCHAR(20)  NOT NULL COMMENT 'INDIVIDUAL / SOLE_PROPRIETOR / CORPORATE',
    status                    VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACTIVE/SUSPENDED/CLOSED',
    commission_rate_bps       INT          NOT NULL DEFAULT 1000 COMMENT '1000 = 10.00%',
    commission_effective_from DATETIME     NOT NULL,
    business_registration_no  VARCHAR(20)  NULL,
    mail_order_no             VARCHAR(40)  NULL COMMENT '통신판매업 신고번호(전자상거래법 §20② 표시 항목)',
    contact_email             VARCHAR(100) NOT NULL,
    payout_hold_days          INT          NOT NULL DEFAULT 7 COMMENT '결제일+N 이후 지급 가능(환불·분쟁 대비)',
    created_at                DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version                   BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (seller_id),
    UNIQUE KEY uk_seller_no (seller_no),
    UNIQUE KEY uk_seller_member (member_id),
    CONSTRAINT ck_seller_rate CHECK (commission_rate_bps BETWEEN 0 AND 5000),
    CONSTRAINT ck_seller_hold CHECK (payout_hold_days BETWEEN 0 AND 60),
    CONSTRAINT fk_seller_member FOREIGN KEY (member_id) REFERENCES member (member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS seller_settlement_account (
    account_id        BIGINT       NOT NULL AUTO_INCREMENT,
    seller_id         BIGINT       NOT NULL,
    provider          VARCHAR(20)  NOT NULL DEFAULT 'TOSS',
    toss_seller_ref   VARCHAR(20)  NULL COMMENT '토스 지급대행 refSellerId (7~20자, 재사용 불가)',
    provider_seller_id VARCHAR(64) NULL COMMENT '토스 Seller 객체 id (지급 요청 destination)',
    bank_code         VARCHAR(5)   NULL,
    account_number_enc VARBINARY(255) NULL COMMENT '평문 저장 금지 — 애플리케이션 레벨 암호화',
    account_holder    VARCHAR(50)  NULL,
    kyc_status        VARCHAR(24)  NOT NULL DEFAULT 'PENDING'
        COMMENT 'PENDING/APPROVAL_REQUIRED/PARTIALLY_APPROVED/KYC_REQUIRED/APPROVED/REJECTED',
    weekly_limit_krw  BIGINT       NOT NULL DEFAULT 10000000 COMMENT '개인 셀러 본인인증 후 주 1천만 원 한도',
    verified_at       DATETIME     NULL,
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id),
    UNIQUE KEY uk_ssa_seller (seller_id),
    UNIQUE KEY uk_ssa_toss_ref (toss_seller_ref),
    CONSTRAINT fk_ssa_seller FOREIGN KEY (seller_id) REFERENCES seller (seller_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

**설계 근거**
- `commission_rate_bps`는 **정수 basis point**로 저장합니다. `DECIMAL`·`DOUBLE`은 반올림 자리가 플랫폼마다 달라져 정산 분쟁의 원인이 됩니다.
- `payout_hold_days`는 "결제일 + N일 이후 지급 가능"의 유일한 출처입니다. 코드에 상수로 박지 않습니다(셀러별 협상·리스크 등급 차등).
- `member_id`는 Phase 3에서만 채웁니다. Phase 1~2에서 회원과 셀러를 억지로 연결하면 "운영자 계정 = 판매자"라는 잘못된 결합이 생깁니다.

### 3-3. 변경: `product` · `order_items` · `orders` (수수료 스냅샷)

```sql
ALTER TABLE product
    ADD COLUMN seller_id BIGINT NULL AFTER product_id,
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'DRAFT/ACTIVE/HIDDEN',
    ADD COLUMN commission_override_bps INT NULL COMMENT '상품별 예외 요율(없으면 seller 요율)';

-- 백필(기본 셀러) 후 NOT NULL + FK
UPDATE product SET seller_id = (SELECT seller_id FROM seller WHERE seller_no = 'SAEO-OWNER-001')
 WHERE seller_id IS NULL;
ALTER TABLE product
    MODIFY COLUMN seller_id BIGINT NOT NULL,
    ADD CONSTRAINT fk_product_seller FOREIGN KEY (seller_id) REFERENCES seller (seller_id),
    ADD KEY idx_product_seller_status (seller_id, status);

ALTER TABLE order_items
    ADD COLUMN seller_id BIGINT NULL AFTER product_id,
    ADD COLUMN seller_name_snapshot VARCHAR(80) NULL,
    ADD COLUMN seller_mail_order_no_snapshot VARCHAR(40) NULL,
    ADD COLUMN commission_rate_bps INT NULL,
    ADD COLUMN commission_amount BIGINT NULL COMMENT '수수료 공급가액(부가세 제외)',
    ADD COLUMN commission_vat_amount BIGINT NULL,
    ADD COLUMN seller_payable_amount BIGINT NULL;

-- 과거 주문 백필: 자사 판매 = 수수료 0
UPDATE order_items SET seller_id = (SELECT seller_id FROM seller WHERE seller_no='SAEO-OWNER-001'),
       seller_name_snapshot = 'SAEO LAB', commission_rate_bps = 0, commission_amount = 0,
       commission_vat_amount = 0, seller_payable_amount = line_amount
 WHERE seller_id IS NULL;

ALTER TABLE order_items
    MODIFY COLUMN seller_id BIGINT NOT NULL,
    MODIFY COLUMN commission_rate_bps INT NOT NULL,
    MODIFY COLUMN commission_amount BIGINT NOT NULL,
    MODIFY COLUMN commission_vat_amount BIGINT NOT NULL,
    MODIFY COLUMN seller_payable_amount BIGINT NOT NULL,
    ADD CONSTRAINT fk_order_items_seller FOREIGN KEY (seller_id) REFERENCES seller (seller_id),
    ADD CONSTRAINT ck_oi_split CHECK (
        commission_amount >= 0 AND commission_vat_amount >= 0 AND seller_payable_amount >= 0
        AND seller_payable_amount + commission_amount + commission_vat_amount = line_amount),
    ADD KEY idx_oi_seller_order (seller_id, order_id);

ALTER TABLE orders
    ADD COLUMN platform_fee_amount BIGINT NOT NULL DEFAULT 0 COMMENT '수수료 공급가액 합',
    ADD COLUMN commission_vat_amount BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN seller_payable_total BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN settlement_eligible_at DATETIME NULL COMMENT 'max(paid_at)+hold_days';
```

**수수료 계산 규칙 (코드가 아니라 계약으로 고정)**

```
feeNet        = FLOOR(lineAmount * rateBps / 10000)   -- 수수료 공급가액, 1원 미만 절사
feeVat        = FLOOR(feeNet / 10)                    -- 부가세(플랫폼이 과세사업자일 때)
sellerPayable = lineAmount - feeNet - feeVat          -- 절사 잔차는 판매자에게 귀속

불변식: sellerPayable + feeNet + feeVat = lineAmount  (CHECK 제약 + 테스트로 고정)
예) 30,000원 × 10% → feeNet 3,000 · feeVat 300 · sellerPayable 26,700
```

- **주문 시점 스냅샷**: 요율은 주문 생성 순간 `product.commission_override_bps` → `seller.commission_rate_bps` 순으로 확정해 `order_items`에 저장. 이후 요율을 바꿔도 과거 주문의 정산액은 변하지 않습니다(기존 "가격 스냅샷" 테스트와 같은 원리).
- **부가세 처리**: 플랫폼이 간이과세자이거나 면세 사업이면 `feeVat`은 0이 되고 `feeNet`에 포함됩니다. 그래서 컬럼을 합치지 않고 분리해 둡니다(세무 유형이 바뀌어도 스키마 변경 없음).
- **`seller_name_snapshot`·`seller_mail_order_no_snapshot`**: 전자상거래법 §20②이 요구하는 판매자 신원정보를 **주문 시점 값으로** 영수증·주문내역에 다시 그리기 위한 것입니다. 셀러가 상호를 바꿔도 과거 영수증이 흔들리지 않습니다.

### 3-4. 신규 3: `settlement_ledger` — 복식부기 원장

돈이 움직이는 모든 사건을 **차변/대변 쌍**으로 남깁니다. 이 테이블 하나가 "얼마를 누구에게 줘야 하는가"의 유일한 진실입니다. 잔액 컬럼을 두고 UPDATE 하지 않습니다(잔액은 SUM으로 유도).

```sql
CREATE TABLE IF NOT EXISTS settlement_ledger (
    entry_id        BIGINT       NOT NULL AUTO_INCREMENT,
    entry_group     VARCHAR(80)  NOT NULL COMMENT 'ORDER:20261216-0001:PAID, PAYOUT:PO-20261223-001:PAID …',
    entry_seq       INT          NOT NULL COMMENT '그룹 내 순번(1..n)',
    account_code    VARCHAR(20)  NOT NULL,
    seller_id       BIGINT       NULL,
    order_id        BIGINT       NULL,
    order_item_id   BIGINT       NULL,
    payout_id       BIGINT       NULL,
    refund_id       BIGINT       NULL,
    debit_amount    BIGINT       NOT NULL DEFAULT 0,
    credit_amount   BIGINT       NOT NULL DEFAULT 0,
    currency        CHAR(3)      NOT NULL DEFAULT 'KRW',
    occurred_at     DATETIME     NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    memo            VARCHAR(255) NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (entry_id),
    UNIQUE KEY uk_ledger_idem (idempotency_key, entry_seq),
    KEY idx_ledger_seller_acct (seller_id, account_code, occurred_at),
    KEY idx_ledger_group (entry_group),
    KEY idx_ledger_item (order_item_id),
    CONSTRAINT ck_ledger_nonneg CHECK (debit_amount >= 0 AND credit_amount >= 0),
    CONSTRAINT ck_ledger_one_side CHECK (
        (debit_amount > 0 AND credit_amount = 0) OR (credit_amount > 0 AND debit_amount = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

**계정과목(코드 고정, enum으로 관리)**

| 코드 | 이름 | 의미 |
|---|---|---|
| `1000` | `CASH_IN_TRANSIT` | PG가 받았지만 아직 우리 계좌로 안 들어온 돈 |
| `1100` | `PLATFORM_BANK` | 실제 입금된 우리 계좌 |
| `2000` | `SELLER_PAYABLE` | **판매자에게 줄 돈(우리가 보관 중)** |
| `2100` | `PAYOUT_IN_TRANSIT` | 지급 요청했지만 아직 도착 확인 안 된 돈 |
| `3000` | `PLATFORM_FEE_REVENUE` | 우리 수수료 수익(공급가액) |
| `3100` | `VAT_OUTPUT` | 수수료에 대한 부가세 예수금 |
| `3200` | `SELLER_WITHHOLDING_PAYABLE` | 판매자 원천징수 예수금(적용 시) |
| `4000` | `PG_FEE_EXPENSE` | PG 수수료(비용) |
| `4100` | `PG_FEE_VAT_INPUT` | PG 수수료 매입세액 |
| `5000` | `REFUND_PAYABLE` | 환불 대기 |
| `5100` | `CHARGEBACK_LOSS` | 지급 후 회수 불가 손실 |

**전기 규칙(사건 → 분개)**

| 사건 | entry_group | 차변 | 대변 |
|---|---|---|---|
| 결제 승인(주문 1건) | `ORDER:{orderNo}:PAID` | 1000 총액 | 2000 셀러별 지급액 / 3000 수수료 / 3100 수수료 부가세 |
| PG 정산 입금 | `SETTLE:{yyyyMMdd}` | 1100 실입금, 4000 PG수수료, 4100 매입세액 | 1000 총액 |
| 환불 완료 | `REFUND:{refundId}:DONE` | 2000·3000·3100 (비율 역분개), 5000(회수불가분) | 1000 (또는 1100) |
| 지급 요청 | `PAYOUT:{payoutNo}:REQUESTED` | 2000 | 2100 |
| 지급 완료(웹훅) | `PAYOUT:{payoutNo}:PAID` | 2100 | 1100 |
| 지급 실패(웹훅) | `PAYOUT:{payoutNo}:FAILED` | 2100 | 2000 |
| 지급 후 취소(회수 불가) | `PAYOUT:{payoutNo}:REVERSED` | 2000 | 5100 |

**불변식 3개 (테스트로 고정)**
1. 같은 `entry_group` 안에서 `SUM(debit) = SUM(credit)`
2. `(idempotency_key, entry_seq)` 중복 불가 → 같은 사건 재처리 시 새 행 0건
3. `SUM(2000.credit - 2000.debit)` = 지급해야 할 잔액 ≥ 0 (음수면 즉시 알람)

**셀러 잔액·지급 대상 조회 (뷰 2개)**

```sql
CREATE OR REPLACE VIEW v_seller_payable AS
SELECT s.seller_id, s.seller_no, s.display_name,
       COALESCE(SUM(CASE WHEN l.account_code = '2000' THEN l.credit_amount - l.debit_amount END), 0) AS payable_balance
  FROM seller s
  LEFT JOIN settlement_ledger l ON l.seller_id = s.seller_id
 GROUP BY s.seller_id, s.seller_no, s.display_name;

CREATE OR REPLACE VIEW v_payout_eligible_item AS
SELECT oi.order_item_id, oi.seller_id, oi.seller_payable_amount,
       oi.seller_payable_amount
       + COALESCE((SELECT SUM(l.debit_amount - l.credit_amount)      -- 환불로 깎인 만큼 차감
                     FROM settlement_ledger l
                    WHERE l.order_item_id = oi.order_item_id AND l.account_code = '2000'), 0) AS net_payable
  FROM order_items oi
  JOIN orders o ON o.order_id = oi.order_id
 WHERE o.status = 'PAID'
   AND o.settlement_eligible_at IS NOT NULL
   AND o.settlement_eligible_at <= NOW()
   AND NOT EXISTS (SELECT 1 FROM payout_item pi WHERE pi.order_item_id = oi.order_item_id);
```

### 3-5. 신규 4~6: `payout_batch` · `payout_item` · `payout_event`

```sql
CREATE TABLE IF NOT EXISTS payout_batch (
    payout_id          BIGINT       NOT NULL AUTO_INCREMENT,
    payout_no          VARCHAR(40)  NOT NULL,
    seller_id          BIGINT       NOT NULL,
    period_start       DATE         NULL,
    period_end         DATE         NULL,
    amount             BIGINT       NOT NULL COMMENT '원장에서 산출한 지급액(클라이언트 입력 금지)',
    status             VARCHAR(24)  NOT NULL DEFAULT 'DRAFT'
        COMMENT 'DRAFT/REQUESTED/APPROVAL_PENDING/PROCESSING/PAID/FAILED/CANCELED/REVERSED',
    idempotency_key    VARCHAR(100) NOT NULL,
    provider           VARCHAR(20)  NOT NULL DEFAULT 'TOSS',
    provider_payout_ref VARCHAR(64) NULL COMMENT 'refPayoutId(요청 시 우리가 생성)',
    provider_payout_id  VARCHAR(64) NULL COMMENT '토스 Payout id',
    requested_by       VARCHAR(100) NULL,
    approved_by        VARCHAR(100) NULL,
    requested_at       DATETIME     NULL,
    approved_at        DATETIME     NULL,
    settled_at         DATETIME     NULL COMMENT 'PAID 확인 시각(웹훅)',
    failure_code       VARCHAR(40)  NULL,
    failure_message    VARCHAR(255) NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version            BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (payout_id),
    UNIQUE KEY uk_payout_no (payout_no),
    UNIQUE KEY uk_payout_idem (idempotency_key),
    KEY idx_payout_seller_status (seller_id, status),
    CONSTRAINT fk_payout_seller FOREIGN KEY (seller_id) REFERENCES seller (seller_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payout_item (
    payout_item_id BIGINT NOT NULL AUTO_INCREMENT,
    payout_id      BIGINT NOT NULL,
    order_item_id  BIGINT NOT NULL,
    amount         BIGINT NOT NULL,
    created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (payout_item_id),
    UNIQUE KEY uk_payout_item_order_item (order_item_id),   -- ★ 이중지급 차단의 핵심
    CONSTRAINT fk_pi_payout FOREIGN KEY (payout_id) REFERENCES payout_batch (payout_id),
    CONSTRAINT fk_pi_order_item FOREIGN KEY (order_item_id) REFERENCES order_items (order_item_id),
    CONSTRAINT ck_pi_amount CHECK (amount <> 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payout_event (
    event_id     BIGINT       NOT NULL AUTO_INCREMENT,
    payout_id    BIGINT       NOT NULL,
    from_status  VARCHAR(24)  NULL,
    to_status    VARCHAR(24)  NOT NULL,
    source       VARCHAR(20)  NOT NULL COMMENT 'SYSTEM/OPERATOR/WEBHOOK',
    reason       VARCHAR(255) NULL,
    payload_json JSON         NULL COMMENT '웹훅 원문(민감정보 제외)',
    occurred_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id),
    KEY idx_payout_event (payout_id, occurred_at),
    CONSTRAINT fk_pe_payout FOREIGN KEY (payout_id) REFERENCES payout_batch (payout_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

### 3-6. 신규 7~8: `refund`, `webhook_inbox`

```sql
CREATE TABLE IF NOT EXISTS refund (
    refund_id          BIGINT       NOT NULL AUTO_INCREMENT,
    order_id           BIGINT       NOT NULL,
    order_item_id      BIGINT       NULL COMMENT '부분환불 대상. NULL이면 주문 전체',
    amount             BIGINT       NOT NULL,
    reason             VARCHAR(255) NULL,
    status             VARCHAR(20)  NOT NULL DEFAULT 'REQUESTED' COMMENT 'REQUESTED/APPROVED/DONE/FAILED',
    provider_refund_key VARCHAR(120) NULL,
    requested_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at       DATETIME     NULL,
    PRIMARY KEY (refund_id),
    UNIQUE KEY uk_refund_provider_key (provider_refund_key),
    KEY idx_refund_order (order_id),
    CONSTRAINT fk_refund_order FOREIGN KEY (order_id) REFERENCES orders (order_id),
    CONSTRAINT fk_refund_item FOREIGN KEY (order_item_id) REFERENCES order_items (order_item_id),
    CONSTRAINT ck_refund_amount CHECK (amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS webhook_inbox (
    inbox_id       BIGINT       NOT NULL AUTO_INCREMENT,
    provider       VARCHAR(20)  NOT NULL,
    event_type     VARCHAR(60)  NOT NULL,
    event_id       VARCHAR(120) NOT NULL,
    payload_json   JSON         NULL,
    signature_valid TINYINT(1)  NOT NULL DEFAULT 0,
    received_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at   DATETIME     NULL,
    process_result VARCHAR(40)  NULL,
    PRIMARY KEY (inbox_id),
    UNIQUE KEY uk_webhook_event (provider, event_id),    -- ★ 중복 웹훅 무시
    KEY idx_webhook_pending (processed_at, received_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

### 3-7. 제약 요약 — "돈이 두 번 나가지 않게" 막는 4겹

| 겹 | 장치 | 막는 사고 |
|---|---|---|
| 1. 주문 | `uk_orders_member_idem` (기존) | 새로고침 연타로 주문 2건 |
| 2. 결제 | `uk_payments_payment_key` (기존) | 같은 결제 승인 2회 반영 |
| 3. 원장 | `uk_ledger_idem (idempotency_key, entry_seq)` | 같은 사건 재전기로 잔액 부풀림 |
| 4. 지급 | `uk_payout_item_order_item` + `uk_payout_idem` | **같은 주문상품을 두 번 지급** |

---

## 4. 도메인 진화 — 새로 만들 클래스

### 4-1. 패키지 구조 (기존 규칙 유지: 도메인별 폴더 + `api`/`web` 분리)

```
com.atlas.shop
├── seller/        Seller, SellerSettlementAccount, SellerRepository, SellerService, SellerDtos
├── marketplace/   CommissionPolicy (요율 산출·반올림), MarketplaceDtos
├── settlement/    SettlementLedgerEntry, LedgerAccount, LedgerService, PayoutBatch, PayoutItem,
│                  PayoutEvent, PayoutService, PayoutStateMachine, PayoutRepository
├── payout/gateway/ PayoutGateway(인터페이스), MockPayoutGateway, TossPayoutGateway(스텁)
├── refund/        Refund, RefundService, RefundRepository
└── webhook/       WebhookInbox, WebhookController, TossWebhookVerifier
```

**`PaymentGateway`와 대칭 설계**: 지급도 인터페이스로 분리합니다. 지금은 `MockPayoutGateway`(항상 성공, `fail_` 접두사로 실패 시뮬레이션)로 테스트하고, 계약 후 `TossPayoutGateway` 구현체만 추가합니다. `PaymentService`/`OrderService`가 PG 교체에 영향받지 않았던 것과 같은 성질을 유지합니다.

```java
public interface PayoutGateway {
    PayoutResult requestPayout(PayoutRequest request);   // refPayoutId, amount, sellerRef, scheduleType
    PayoutBalance balance();                              // availableAmount / pendingAmount
    void registerSeller(SellerRegistration registration);  // 셀러 등록 + KYC 트리거
}
```

### 4-2. `CommissionPolicy` — 계산을 한 곳에

```java
public record Commission( int rateBps, long feeNet, long feeVat, long sellerPayable ) {}

public Commission calculate(long lineAmount, int rateBps) {
    long feeNet = Math.floorDiv(lineAmount * rateBps, 10_000);   // 내림
    long feeVat = Math.floorDiv(feeNet, 10);
    long payable = lineAmount - feeNet - feeVat;
    if (payable < 0) throw new ApiException(ErrorCode.INVALID_COMMISSION);   // 요율 상한 50% 제약으로 방어
    return new Commission(rateBps, feeNet, feeVat, payable);
}
```

요율 결정 순서: `product.commission_override_bps` → `seller.commission_rate_bps` → 없으면 예외(기본값으로 조용히 0을 쓰지 않는다).

### 4-3. `LedgerService` — 전기 API는 2개뿐

```java
/** 사건 단위로 분개를 1회만 기록. 이미 있으면 기존 결과를 그대로 반환(멱등). */
LedgerPosting post(String eventKey, List<Entry> entries);

/** 셀러 잔액(2000 계정). 지급 가능 금액의 유일한 출처. */
long payableBalance(long sellerId);
```

- `post`는 트랜잭션 안에서 ① `eventKey` 존재 확인 ② `SUM(debit)==SUM(credit)` 검사 ③ 전체 insert. 하나라도 실패하면 **전부 롤백**(부분 전기 금지).
- `@Transactional(propagation = REQUIRED)`로 **결제 승인 트랜잭션과 같은 트랜잭션**에 묶습니다. "결제는 승인됐는데 원장에 안 남는" 상태를 만들지 않기 위해서입니다. PG 승인 호출은 트랜잭션 밖에서 먼저 하고, 승인 결과로 트랜잭션을 열어 `order PAID + 원장 전기`를 함께 커밋합니다(기존 `PaymentService.confirm` 구조 그대로).

### 4-4. 지급 상태머신 (`PayoutStateMachine`)

| 현재 | 이벤트 | 다음 | 트리거 | 부수 효과 |
|---|---|---|---|---|
| `DRAFT` | 지급 요청 | `REQUESTED` | 운영자/스케줄러 | 원장 `PAYOUT:{no}:REQUESTED` 전기, `refPayoutId` 생성 |
| `REQUESTED` | PG 접수(승인대기) | `APPROVAL_PENDING` | API 응답 | `approved_by` 대기 |
| `REQUESTED`/`APPROVAL_PENDING` | PG 접수(진행) | `PROCESSING` | API 응답 | — |
| `APPROVAL_PENDING` | 승인 | `PROCESSING` | 상점관리자(사람) | `approved_by`, `approved_at` |
| `APPROVAL_PENDING` | 반려/만료 | `CANCELED` | 상점관리자/만료 | 원장 `PAYOUT:{no}:FAILED`(2100→2000) |
| `PROCESSING` | `payout.changed=SUCCEEDED` | `PAID` | 웹훅 | 원장 `PAYOUT:{no}:PAID`(2100→1100), `settled_at` |
| `PROCESSING` | `payout.changed=FAILED` | `FAILED` | 웹훅 | `failure_code`, 원장 역분개 |
| `FAILED` | 재시도 | `REQUESTED` | 운영자 | **새 `idempotency_key`**(기존 키 재사용 금지) |
| `PAID` | 회수 필요 | `REVERSED` | 운영자 | 원장 `PAYOUT:{no}:REVERSED`(2000→5100), 다음 정산에서 상계 |

**규칙 5개**
1. 모든 전이는 `UPDATE payout_batch SET status=:to WHERE payout_id=:id AND status=:from` — 영향 행 0이면 "낡은 상태" 예외(동시성 방어). `@Version`과 병행.
2. 모든 전이는 `payout_event`에 기록. 웹훅 원문은 마스킹 후 `payload_json`.
3. 멱등키는 **요청 시도 단위**로 새로 만듭니다. 같은 키로 재요청하면 "기존 결과 조회"가 정답이고, 실패 후 재시도는 새 키입니다(토스 문서도 "에러 후 멱등키를 바꿔 재시도하는 것은 위험"이라 경고하므로, **에러 원인 확인 후 재시도**를 상태머신에 강제).
4. `PAID`는 종결 상태입니다. 지급 후 회수는 불가(토스 문서 명시)하므로 취소가 아니라 `REVERSED`(채권 전환)만 허용.
5. 지급 금액은 `v_payout_eligible_item` 합계로만 산출하고, 요청 직전에 `SUM(payout_item.amount)`와 재대사합니다.

### 4-5. 주문 → 결제 → 정산 → 지급 시퀀스

```
[구매자]
POST /api/orders  (Idempotency-Key)
  └ OrderService.createOrder
      · 상품별 seller_id·요율 확정 → CommissionPolicy.calculate
      · order_items: 가격 + 수수료/셀러 스냅샷 저장
      · orders: total_amount, platform_fee_amount, seller_payable_total
      · status = PENDING_PAYMENT

POST /api/payments/confirm  { paymentKey, orderId, amount }
  └ PaymentService.confirm
      · 서버 금액 검증(amount == orders.total_amount)            ← 기존
      · PG 승인(PaymentGateway)                                   ← 기존
      · [TX] 재고 차감 + status=PAID + payments APPROVED
             + orders.settlement_eligible_at = now + seller.payout_hold_days
             + ledger.post("ORDER:{no}:PAID", …)                   ← 신규
      · 응답에 원장 결과 요약 포함

[D+4] 카드사 → PG → 우리 계좌
  └ SettlementReconcileJob
      · 토스 정산 내역 API 조회 → 하루 1건 ledger.post("SETTLE:{date}", PG수수료 포함)

[D+payout_hold_days] 지급 배치
  └ PayoutScheduler
      · v_payout_eligible_item → 셀러별 DRAFT payout_batch + payout_item
      · 원장 2000 잔액과 대사(불일치 시 배치 중단·알람)
      · 운영자 승인 → REQUESTED → PayoutGateway.requestPayout()

[웹훅] POST /api/webhooks/toss/payout
  └ WebhookController → verify signature → webhook_inbox(UNIQUE) → PayoutService.applyEvent
```

---

## 5. 마이그레이션 계획 (Flyway 도입)

지금은 `ddl-auto`(H2 create / MySQL update)로 충분하지만, **운영 데이터가 생기는 순간부터** 자동 스키마 변경은 위험합니다. Phase 1 실결제를 켜기 전에 Flyway를 넣습니다.

| 버전 | 내용 | 되돌리기 |
|---|---|---|
| `V1__baseline.sql` | 현재 `docs/mysql-schema.sql` 9개 테이블 그대로 | — |
| `V2__seller.sql` | `seller`, `seller_settlement_account` + 기본 셀러 1행 시드 | 테이블 DROP |
| `V3__product_order_seller.sql` | `product.seller_id` 추가 → 백필 → NOT NULL·FK, `order_items`·`orders` 컬럼 추가·백필 | 컬럼 DROP(데이터 손실 없음, 계산으로 복원 가능) |
| `V4__ledger.sql` | `settlement_ledger` + 뷰 2개 | 테이블 DROP(원장은 원본 주문에서 재생성 가능) |
| `V5__payout.sql` | `payout_batch`/`item`/`event`/`refund`/`webhook_inbox` | 테이블 DROP |

**무중단 3원칙**
1. **추가 → 백필 → 제약** 순서(한 번에 NOT NULL + FK를 걸지 않는다).
2. 새 컬럼은 항상 기본값 또는 NULL 허용으로 먼저 추가(구버전 앱이 동시에 떠 있어도 안전).
3. 원장은 **과거 주문에서 재생성 가능**하게 만든다(재생성 스크립트를 `docs/`에 두고, "원장 = 주문의 함수"임을 유지). 그래야 사고 시 복구가 가능합니다.

**원장 재생성 검증 쿼리**

```sql
-- 주문상품별 지급액 합 == 원장 2000 크레딧 합 (0원이어야 정상)
SELECT ABS(
  (SELECT COALESCE(SUM(seller_payable_amount),0) FROM order_items) -
  (SELECT COALESCE(SUM(credit_amount - debit_amount),0) FROM settlement_ledger
    WHERE account_code='2000')
) AS diff;
```

---

## 6. 테스트 계획 — 30 → 48

기존 30개는 **한 개도 수정하지 않고** 통과해야 합니다(기본 셀러 수수료 0%로 시드하면 기존 기대값이 그대로 성립).

| 단계 | 테스트 클래스 | 수 | 검증 |
|---|---|---:|---|
| Phase 1 | `SellerSeedTest` | 2 | 기본 셀러 시드 1명, 모든 상품이 그 셀러 소유, 수수료 0% |
| Phase 1 | `OrderSellerSnapshotTest` | 2 | 주문에 셀러 스냅샷 기록, 요율 변경 후에도 과거 주문 불변 |
| Phase 2 | `CommissionSnapshotTest` | 3 | 요율 변경 전/후 주문 분리, 0%·50% 경계, 반올림 불변식(`payable+fee+vat=line`) |
| Phase 2 | `SellerScopedAuthTest` | 3 | 판매자는 자기 상품만 CRUD, 남의 상품 403, ADMIN 전체 |
| Phase 2 | `SettlementReportTest` | 2 | 기간별 셀러 지급 예정액 리포트 = 원장 합계 |
| Phase 3 | `LedgerPostingTest` | 4 | 승인 시 차=대, 재처리 시 중복 0, 환불 역분개, 계정별 잔액 |
| Phase 3 | `PayoutStateMachineTest` | 4 | 정상 흐름, 중복 요청 멱등, FAILED 재시도, PAID→REVERSED만 허용 |
| Phase 3 | `PayoutAllocationTest` | 2 | 같은 order_item 이중 배분 0, 잔액 초과 요청 거절 |
| Phase 3 | `WebhookIdempotencyTest` | 2 | 중복 이벤트 1회 처리, 서명 불일치 거절 |
| **합계** | 9 클래스 | **+24** | **30 → 54** (최소 게이트는 48) |

**게이트 정의**
- Phase 1 오픈 조건: 기존 30 + 신규 4 = **34 통과**
- Phase 2 오픈 조건: **+8 → 42 통과**
- Phase 3(실지급) 오픈 조건: **+12 → 54 통과** + §7 법적 게이트 전부 통과 + 스테이징에서 `MockPayoutGateway`로 100건 지급 리허설

---

## 7. 법적 게이트 — 실지급 스위치를 켜기 전 체크리스트

> 근거: 전자상거래법(2026-07-21 시행), 전자금융거래법(2025-12-16 개정·2026-12-17 시행), 금융위원회 2024-06-24 보도설명자료, 토스페이먼츠 지급대행 문서. 상세 인용은 §25-C 참고.

| # | 게이트 | 무엇을 확인 | 통과 증거 | 현재 |
|---|---|---|---|---|
| G1 | 사업자등록 | 업종(722000/525101 등), 과세 유형 | 사업자등록증명 | 미완 |
| G2 | 통신판매업 신고 | **중개 포함 여부를 관할 구청에 서면 확인** (전자상거래법 §12, §20) | 신고번호·접수증 | 미완 |
| G3 | PG 계약 | 토스페이먼츠 MID, 카드 3.4%+VAT | 계약서·상점 ID | 미완 |
| G4 | **지급대행 계약** | 오픈마켓 전용 지급대행, KYC·권한분리·JWE 보안키 | 계약서·`refSellerId` 발급 | 미완 |
| G5 | 판매자 계약서 | 수수료율·정산주기·환불·분쟁·해지 | 셀러 서명본 | 미완 |
| G6 | 판매자 신원 표시 | 상호·대표자·주소·연락처·통신판매업 신고번호를 **주문 전** 노출(§20②) | 화면 캡처·`seller_*_snapshot` | 미완 |
| G7 | 개인정보 | 계좌·주민번호 최소 수집, 암호화, 보유기간 | 처리방침·암호화 코드 | 부분(컬럼만 설계) |
| G8 | 세무 | 수수료 매출 세금계산서, **판매자 원천징수 주체** 확정, PG 수수료 매입세액 | 세무사 확인서 | 미완 |
| G9 | 정산자금 미보관 | 우리 계좌 경유 금지(지급대행 구조), 자금 흐름도 | 아키텍처 리뷰 1장 | 설계 완료 |
| G10 | 분쟁·환불 | 환불 정책, 구매안전서비스(에스크로) 고지 | 약관·화면 | 미완 |

**왜 "직접 정산"이 안 되는가 (숫자)**
- 2025-12-16 개정 전자금융거래법은 **PG업의 정의를 "제3자 간 거래에서 대가를 수수하고 정산을 대행하는 것"으로 명확히** 했고, 2026-12-17부터 시행됩니다. 우리가 구매자 돈을 받아 셀러에게 나눠 주면 이 정의에 정면으로 해당합니다.
- 미등록 PG 영업: **3년 이하 징역 또는 2천만 원 이하 벌금**(금융위 2024-06-24 설명자료).
- PG 등록 자체의 벽: 분기 전자금융거래 300억 원 초과 시 자본금 **20억 원**(기존 10억 → 상향, 2026-12-17 시행). 1인 사업자에게 사실상 불가능한 문턱입니다.
- 그래서 **G4(지급대행 계약) 없이는 Phase 3 코드가 완성돼 있어도 스위치를 켜지 않습니다.** 이 문서의 코드 설계는 "지급대행이 있을 때 정확히 동작하는" 것을 전제로 하고, 지급 요청 어댑터를 `MockPayoutGateway`로 두어 계약 전까지는 지급이 실제로 나가지 않게 합니다.

**Stripe Connect에 대한 정확한 이해**
- Stripe의 결제 지원 국가 목록(2026-12 기준)에 **대한민국은 없습니다.** 한국 거주자가 Stripe 가맹점 계좌를 직접 열 수 없습니다.
- Stripe Connect의 "connected account" 국가 목록에는 South Korea가 포함되어 있지만, **플랫폼(우리)이 Stripe 계정을 열 수 있는 국가여야** Connect를 쓸 수 있습니다. 즉 미국 법인(Stripe Atlas 등) 없이는 국내에서 Connect로 정산 구조를 만들 수 없습니다.
- 결론: **국내 판매자 대상 = 토스 지급대행**, 해외 판매(영문 PDF) = Paddle/Polar 같은 MoR 또는 자체 Stripe(미국 법인) — 이 순서입니다.

---

## 8. 운영·대사 (돈이 걸린 부분의 일상 점검)

**일일 대사 3종 (불일치 1건이라도 있으면 알람)**

| # | 비교 A | 비교 B | 불일치 시 조치 |
|---|---|---|---|
| R1 | `orders`의 당일 PAID 합계 | 토스 정산 내역(당일) | PG 콘솔에서 건별 대조, 승인 누락 주문 확인 |
| R2 | `order_items.seller_payable_amount` 합 | 원장 `2000` 크레딧 합 | 원장 재생성 스크립트 실행 후 diff 0 확인 |
| R3 | `payout_batch` PAID 합 | 원장 `2100` 차변 합 · 토스 payout 조회 | 웹훅 누락 여부 확인(재수신 큐) |

**장애 시나리오 5개와 대응**

| 시나리오 | 증상 | 대응 |
|---|---|---|
| PG 승인 성공 + 원장 전기 실패 | `payments=APPROVED`인데 `orders=PAID` 아님 | 같은 트랜잭션이므로 롤백 → 재시도. PG 승인은 살아 있으므로 paymentKey로 재확인 후 재처리 |
| 웹훅 중복 | 같은 `payout.changed` 2회 | `webhook_inbox` UNIQUE로 1회만 처리, 2번째는 200 응답 후 무시 |
| 웹훅 순서 뒤바뀜 | `FAILED` 후 `SUCCEEDED` 도착 | 상태머신이 `PROCESSING`에서만 전이 허용, 낡은 이벤트는 `payout_event`에만 기록 |
| 지급 요청 타임아웃 | 결과 불명 | **재요청 금지** — `refPayoutId`/`provider_payout_id`로 조회 후 상태 확정 |
| 지급 후 환불 | 회수 불가 | `PAID`는 종결, `REVERSED`로 채권 전환 후 다음 정산 상계(잔액 음수 허용 구간 별도 정의) |

---

## 9. 리스크 & 명시적 비목표

**리스크**
1. **규제 변동**: 전자금융거래법 시행령·감독규정이 2026-12-17 시행되고 세칙이 2026년 중 시행 예정입니다. 지급대행 계약 조건(정산주기·보관 방식)이 바뀔 수 있어, PG 어댑터를 인터페이스로 분리해 두는 것이 방어책입니다.
2. **지급대행 한도**: 개인·개인사업자 셀러는 본인인증 후 **주 1천만 원 미만**만 지급 가능하고, 초과하려면 KYC 심사가 필요합니다(토스 문서). 성장 시 병목이므로 셀러 온보딩 화면에 한도를 명시합니다.
3. **MoR 공급자 종료 리스크**: Lemon Squeezy는 2026-11-16 신규 가입을 닫고 2027-03-31 결제를 종료합니다. 우리 수익의 한 축이 특정 MoR에 걸리면 같은 일이 반복됩니다 → §25-A의 "3중 방어(이메일 리스트·자체몰·데이터 백업)" 유지.
4. **세무 불확실성**: 판매자 원천징수(3.3%) 주체·방식은 지급대행 구조에서 확정되지 않았습니다. G8 전까지 실지급 금지.
5. **정산 지연 = 신뢰 붕괴**: 셀러에게는 "우리 정산 지연"이 곧 이탈입니다. R3 대사를 매일 돌리는 이유입니다.

**비목표 (Phase 3까지 만들지 않음)**
- 실시간(당일) 정산, 다중 통화 정산, 구독·정기결제, 쿠폰·배송지·배송추적, 세금계산서 자동 발행, 셀러 셀프 온보딩 UI(Phase 3 후반), 리뷰 조작 탐지 ML.

---

## 10. 단계별 완료 정의 (Definition of Done)

| 단계 | 완료 정의 |
|---|---|
| **Phase 1** | 실카드 소액 결제 1건 → 취소 1건 성공, `seller` 기본 행 1개, `order_items` 셀러 스냅샷 기록, 기존 30 + 신규 4 테스트 통과, 통신판매업 신고번호·사업자정보 화면 표시, 환불 정책 게시 |
| **Phase 2** | 파트너 2명과 위탁 계약 체결(매입/도급), 상품별 `seller_id`·요율 동작, 셀러별 월 정산 명세(수동) 발행, 42 테스트 통과, 판매자 신원정보 주문 전 노출 확인 |
| **Phase 3** | 지급대행 계약(G4) 체결, 원장 전기·지급 상태머신·웹훅 멱등 동작, 일일 대사 R1~R3 30일 연속 diff 0, 54 테스트 통과, 판매자 계약서·KYC·한도 고지 완료 |

---

## 11. 참고

**내부**
- `README.md` — 현재 기능·테스트 수·한계
- `docs/mysql-schema.sql` — 현행 9개 테이블 DDL
- `docs/development-log.md` — 실제 개발 과정(실패 포함)
- `docs/marketplace-baseline-test.log` — 이 문서 작성 시점 `clean test` 결과(30 PASSED)
- `src/main/java/com/atlas/shop/payment/PaymentGateway.java` · `MockPaymentGateway.java` — 지급 어댑터 분리 패턴의 원형
- `src/test/java/com/atlas/shop/OrderPaymentFlowTest.java` — 금액 변조·멱등성 테스트 패턴
- SAEO LAB §25(매대 경제학·자체 마켓플레이스), §23-A 루틴 5(기술·결제 분리), §17-D(KPI)

**외부 (2026-12-16 확인)**
- 금융위원회, 「결제대금 정산에 관여하는 경우 전자지급결제대행업(PG)으로 등록하여야 합니다」 보도설명자료(2024-06-24) — https://www.fsc.go.kr/no010102/82523
- 금융위원회, 「PG업 정산자금 보호 및 경영건전성 확보를 위한 전자금융거래법 시행령 개정안 국무회의 의결」(2026-12-15) — https://www.fsc.go.kr/no010101/88368
- 금융위원회, 전자금융거래법 시행령·감독규정 개정안 입법예고(2026-06-19) — https://www.fsc.go.kr/po010106/87151
- 국가법령정보센터, 전자상거래 등에서의 소비자보호에 관한 법률(2026-07-21 시행) — https://www.law.go.kr/LSW/lsInfoR.do?efYd=20260721&lsiSeq=282793
- 토스페이먼츠 개발자센터, 지급대행하기 — https://docs.tosspayments.com/guides/v2/payouts
- 토스페이먼츠, 정산지급대행 가이드(2026-10-06) — https://www.tosspayments.com/blog/articles/53693
- 토스페이먼츠, 이용요금 안내(신용·체크카드 3.4%, 부가세 별도) — https://www.tosspayments.com/about/fee
- Stripe, Global availability(대한민국 미포함) — https://stripe.com/global
- Stripe, How Connect works(connected account 국가 목록에 South Korea 포함) — https://docs.stripe.com/connect/how-connect-works
- Lemon Squeezy, Saying goodbye to Lemon Squeezy(2026-11-16) — https://www.lemonsqueezy.com/blog/saying-goodbye-to-lemon-squeezy
- Lemon Squeezy, Migration 문서(2027-03-31 결제 종료) — https://docs.lemonsqueezy.com/migration
