# atlas-shop — ShoppingMall × MovieBox 통합 구현

> CI: GitHub Actions 워크플로(`.github/workflows/ci.yml`, 3개 잡: MySQL 8.4 테스트·부팅 스모크·이미지 빌드)는 파일까지
> 작성해 두었고, 이 저장소에는 **아직 추가 전**입니다(실행 이력 0회, 아래 7-2 상태 표). 그전까지의 테스트 실행 근거는 `docs/` 의 로그 파일입니다.

**운영 문서**: [배포 절차서](docs/DEPLOYMENT.md) · [RUNBOOK(장애 대응·롤백·백업)](docs/RUNBOOK.md) · [모니터링 설정](docs/MONITORING.md) · [검증 로그](docs/ops-verification-2026-12-17.log)

Google Drive의 **ShoppingMall**(Spring Boot 상품 CRUD 반제품)을 기반으로,
**MovieBox**의 공지사항 CRUD 템플릿을 **상품 리뷰 모듈**로 옮기고,
MovieBox 매점의 `CartAdd → Cart → Payment → Order → OrderComplete` 흐름을
**장바구니 → 주문 → 결제(목 PG)** 로 구현한 포트폴리오 데모 프로젝트입니다.

> ⚠️ 데모 프로젝트입니다. 결제는 **Mock PG**이며 실제 결제가 아닙니다.
> 상품/회원 데이터는 데모 시드 데이터입니다.

---

## 1. 기술 스택

| 구분 | 사용 |
|---|---|
| 언어/빌드 | Java 21 (Gradle toolchain), Gradle 8.14.3 (wrapper 포함) |
| 프레임워크 | Spring Boot **4.1.0** (Spring Web MVC, Spring Data JPA, Bean Validation, Thymeleaf) |
| DB | 기본: H2 in-memory(MySQL 모드) / 운영·로컬: MySQL 8.4 + **Flyway 마이그레이션**(`src/main/resources/db/migration`) + `docker-compose.yml` |
| 인증 | 세션 기반 로그인 + BCrypt(`spring-security-crypto`), 회원/ADMIN 역할 |
| 테스트 | JUnit 6, AssertJ, MockMvc(`spring-boot-starter-webmvc-test`), H2 |
| 화면 | Thymeleaf 서버 렌더링 (MovieBox JSP 화면 흐름을 옮김) |

> Spring Boot 4에서는 MockMvc 자동설정이 `spring-boot-webmvc-test` 모듈로 분리되어
> `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`를 사용합니다.

---

## 2. 실행 방법

### 2-1. 로컬(H2 in-memory) — 바로 실행

```bash
# JDK 21 필요 (예: Temurin 21)
export JAVA_HOME=/path/to/jdk-21
cd atlas-shop
./gradlew bootRun
# 또는 ./gradlew bootJar && java -jar build/libs/atlas-shop-0.0.1-SNAPSHOT.jar
```

- 접속: http://localhost:8080/products
- H2 콘솔: http://localhost:8080/h2-console (JDBC URL `jdbc:h2:mem:atlasshop`, user `sa`, 비밀번호 없음)
- `DataSeeder`가 앱 시작 시 아래 데모 데이터를 자동 생성합니다.

| 계정 | 이메일 / 비밀번호 | 역할 |
|---|---|---|
| 구매자 | `buyer@atlas.shop` / `password123` | MEMBER, 상품 1(무선 이어폰) 결제완료 주문 1건 보유 → 리뷰 작성 가능 |
| 관리자 | `admin@atlas.shop` / `admin1234` | ADMIN (상품 CRUD, 리뷰 베스트/숨김/복구) |

### 2-2. MySQL 8 프로필

```bash
docker compose up -d          # MySQL 8.4 + 스키마(V1__init.sql) 자동 적용
SPRING_PROFILES_ACTIVE=mysql ./gradlew bootRun
# 환경변수: DB_URL / DB_USERNAME / DB_PASSWORD 로 덮어쓸 수 있음
```

### 2-3. 테스트

```bash
./gradlew clean test
```

**실제 실행 결과 (2026-12-17, Temurin JDK 21.0.13.1, Gradle 8.14.3): `34 tests, 0 failed, BUILD SUCCESSFUL`**
- H2(단위·통합) 34개 통과, **실제 MySQL 8.4.0 에 붙여서도 34개 전부 통과** — [`docs/ops-verification-2026-12-17.log`](docs/ops-verification-2026-12-17.log)
- MySQL 검증 방법: `SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:3306/atlas_shop?... ./gradlew test` (CI 에서는 MySQL 8.4 service container 로 동일 실행)
전체 로그: [`docs/test-run.log`](docs/test-run.log), 실행 스모크 로그: [`docs/smoke-test.log`](docs/smoke-test.log), 행동추적 스모크 로그: [`docs/analytics-smoke.log`](docs/analytics-smoke.log), 앱 기동 로그: [`docs/app-run.log`](docs/app-run.log), 개발 과정 로그: [`docs/development-log.md`](docs/development-log.md)

| 테스트 클래스 | 테스트 수 | 검증 내용 |
|---|---:|---|
| `ReviewFlowTest` | 9 | 리뷰 CRUD, buyerVerified(PAID 주문만), 1인 1리뷰, 작성자/관리자 권한, reported/hidden 스팸 제외, 페이징·검색·정렬, 입력 검증 |
| `OrderPaymentFlowTest` | 8 | Cart→Order→Payment, 서버 금액 검증(변조 거절), 가격 스냅샷, Idempotency-Key, paymentKey 멱등성, PG 거절/재시도, 재고/취소/권한 |
| `AnalyticsFlowTest` | 6 | 행동추적 단건/배치 적재, sendBeacon(text/plain), eventType 검증 및 400 거절, 섹션별 노출·평균 체류(ms)·클릭 요약 집계, 상세 페이지 추적 훅 |
| `ShopPageFlowTest` | 2 | Thymeleaf 화면 흐름(로그인→상품→장바구니→결제→주문완료→주문내역), 화면에서 금액 변조 시 400 |
| `ReviewPageTemplateTest` | 2 | MovieBox 공지사항 템플릿을 옮긴 리뷰 화면 흐름(목록/작성/상세/수정/신고/삭제) |
| `AuthProductApiTest` | 2 | 회원가입/로그인/로그아웃, 상품 CRUD + 관리자 권한 |
| `AtlasShopApplicationTests` | 1 | 컨텍스트 로딩 |
| `OpsBasicsTest` | 4 | 요청 ID(X-Request-Id) 전파·생성, API 오류 JSON 3필드(code/message/requestId), 화면 오류의 요청 ID 전달, `/actuator/health` UP |
| **합계** | **34** | **0 failed** |

---

## 3. 핵심 설계 — MovieBox 템플릿의 쇼핑몰 이식

### 3-1. 공지사항 템플릿 → 상품 리뷰 (1:1 매핑)

| MovieBox 공지사항(내 담당 코드) | → atlas-shop 상품 리뷰 | 파일 |
|---|---|---|
| `NoticeController` `@WebServlet("/notice/*")` 7개 액션: `Notice.do` / `NoticeDetail.do` / `NoticeWrite.do` / `NoticeWriteOk.do` / `NoticeEdit.do` / `NoticeEditOk.do` / `NoticeDeleteOk.do` | `ReviewPageController`: `GET /products/{pid}/reviews` / `GET /reviews/{id}` / `GET /products/{pid}/reviews/new` / `POST /products/{pid}/reviews` / `GET /reviews/{id}/edit` / `POST /reviews/{id}` / `POST /reviews/{id}/delete` + REST `/api/...` | `web/ReviewPageController.java`, `api/ReviewApiController.java` |
| `NoticeDAO` (`getNoticeList`, `getNoticeCount`, `getNoticeById`, `getPinnedNoticeList`, `increaseViewCount`, `insertNotice`, `updateNotice`, `deleteNotice`) | `ProductReviewRepository` + `ReviewService` (`list`, `detail`→조회수 증가, `create`, `update`, `delete`, `changeBest`, `hide`, `restore`) | `review/ProductReviewRepository.java`, `review/ReviewService.java` |
| `form`의 `page`(페이지당 10건) + `keyword` 검색 + `totalPages` + `pinnedList` + `noticeList` | `GET /products/{pid}/reviews?page=&keyword=&sort=` → `page`, `totalCount`, `totalPages`, `bestList`(고정글→베스트 리뷰), `reviewList`(일반 베스트 제외), `averageRating` | `ReviewService.list`, `templates/review/list.html` |
| `notice` 테이블: `notice_id`, `title`, `content`, `writer`, `filename`, `filerealname`, `created_at`, `updated_at`, `view_count`, `is_pinned` | `product_review`: `review_id`, `product_id`(FK), `member_id`(FK), `rating`(1~5), `content`, `photo_filename`, `photo_realname`, `created_at`, `updated_at`, `view_count`, `like_count`, `is_best`(고정 대응), `buyer_verified`, `reported`, `hidden` | `review/ProductReview.java`, `db/migration/V1__init.sql` |
| 첨부파일 `MultipartRequest` + `NoticeFileServlet` | 사진 메타데이터(`photo_filename`, `photo_realname`) 저장. 실제 파일 업로드/다운로드는 다음 단계(현재는 메타데이터만) | — |
| 관리자만 작성/수정/삭제 | 리뷰는 **작성자 본인 또는 관리자**만 수정/삭제, **관리자만** 베스트/숨김/복구. 작성은 **해당 상품을 결제완료(PAID)한 회원만 1건** (`buyerVerified`) | `ReviewService` |
| (MovieBox 팀원 리뷰 코드의) `UNIQUE(movie_id, member_id)`, "예매 회원만 작성" | 같은 규칙을 Spring Data JPQL로 재구현: `UNIQUE(product_id, member_id)`, `OrderItemRepository.countPaidPurchaseOfProduct(memberId, productId, PAID) > 0` (팀원 코드 복사 없음) | `order/OrderItemRepository.java` |
| 스팸 처리 없음 | **`reported` / `hidden` 스팸 제외 필터**: 공개 목록(`bestList`, `reviewList`), 평균 별점, 공개 수, 상세 조회에서 모두 제외. 관리자가 `restore`로 복구 | `ProductReviewRepository`, `ReviewService` |

**buyerVerified 규칙**
- `PAID` 상태 주문의 `order_items`에 해당 상품이 있어야만 리뷰 작성 가능 (PENDING_PAYMENT / PAYMENT_FAILED 주문은 불가).
- 회원×상품당 1건(`uk_product_member`), 중복 시 `409 REVIEW_ALREADY_EXISTS`.
- 작성 시 `buyer_verified = true`를 저장하고 응답/화면에 "구매확정" 배지로 표시.

**스팸 제외 필터 규칙**
- 신고 API(`POST /api/reviews/{id}/report`, 화면 `POST /reviews/{id}/report`) 호출 즉시 `reported = true` → 공개 목록/상세 404/평균 계산에서 제외.
- 관리자 숨김 `POST /api/admin/reviews/{id}/hide` → `hidden = true` → 제외.
- 관리자 복구 `POST /api/admin/reviews/{id}/restore` → `hidden=false, reported=false` → 다시 노출.
- 베스트(`is_best = true`)는 MovieBox 고정글처럼 `bestList`로 따로 보여 주고 일반 목록(`reviewList`)에서는 뺀다.

### 3-2. 매점 주문/결제 → 쇼핑몰 주문/결제

| MovieBox (내 담당) | atlas-shop | 바뀐 점 |
|---|---|---|
| `/store/CartAdd.do` 세션 `Map<Integer,Integer>` | `POST /api/cart/items`, 화면 `POST /cart/add` → `cart_items` 테이블 | 장바구니를 회원별 DB로 옮겨 기기 간 유지, 재고 검증 추가 |
| `/store/Cart.do` `cartItems`/`cartTotal` | `GET /api/cart`, 화면 `GET /cart` | 서버가 상품 가격으로 합계 계산 |
| `/store/Payment.do` 결제 화면 | 화면 `GET /checkout` | 서버 계산 금액·idempotencyKey·paymentKey를 hidden으로 렌더링 |
| `/store/Order.do` → `store_orders` / `store_order_items` 저장 | `POST /api/orders` → `orders` / `order_items` | 주문번호, 상태 세분화(PENDING_PAYMENT/PAYMENT_FAILED/PAID/CANCELLED), `idempotency_key`, `version`, 상태 이력(`order_status_history`), **가격 스냅샷**(`product_name`, `unit_price`, `line_amount`), **서버 금액 계산** |
| `OrderComplete.jsp` | 화면 `GET /orders/{id}/complete` | 주문/결제/이력 표시 |
| `PaymentController`(`/api/bookings/payment-complete`): 클라이언트가 보낸 `amount`를 그대로 저장 | `POST /api/payments/confirm` (`PaymentService.confirm`) | **서버 금액 검증**: `요청 amount == 주문.total_amount`(서버가 계산·스냅샷한 값) 불일치 → `400 PAYMENT_AMOUNT_MISMATCH`, 주문 `PAYMENT_FAILED` + 이력/실패 결제 기록. 재고 재확인, paymentKey 멱등성, 상태 이력 |
| PG 연동 없음 | `PaymentGateway` 인터페이스 + `MockPaymentGateway`(provider `MOCK`, `fail_` 접두사로 거절 시뮬레이션) | 토스페이먼츠 등 실제 PG는 서버에서만 키를 들고 이 인터페이스 구현체만 교체하면 됨 |

**주문 상태 흐름**
```
[장바구니] --POST /api/orders--> PENDING_PAYMENT (order_status_history: null -> PENDING_PAYMENT)
   ├─ (confirm: 금액 불일치 / 재고 부족 / PG 거절) --> PAYMENT_FAILED (이력·실패 결제 기록, 재고 유지)
   │        └─ 새 paymentKey + 올바른 금액으로 재시도 --> PAID
   ├─ (confirm: 금액 일치 + PG 승인) --> PAID (재고 차감, 장바구니 비움, payment APPROVED)
   └─ (결제 전 사용자 취소) --> CANCELLED
```
- **Idempotency-Key 헤더**(회원별 UNIQUE): 같은 키로 `POST /api/orders`를 반복하면 첫 주문을 그대로 반환(200)하며 새 주문을 만들지 않음.
- **paymentKey 멱등성**: 같은 `paymentKey`로 `POST /api/payments/confirm`을 반복하면 기존 승인 결과를 `idempotentReplay=true`로 반환. 재고 차감/이력 추가 없음. 다른 주문에 재사용 시 `409 PAYMENT_KEY_ALREADY_USED`.
- 결제 후 상품 가격이 바뀌어도 검증·차감 기준은 **주문 시점 스냅샷 금액**. 테스트로 고정.
- 결제 완료 주문 취소는 미구현(환불 별도)이며 `409 ORDER_ALREADY_PAID`으로 차단.

### 3-3. 사용자 행동 추적 — Behavior Analytics (`com.atlas.shop.analytics`)

상품 상세 페이지에서 사용자가 **어느 섹션을 얼마나 보고(노출·체류) 무엇을 클릭했는지**를 수집해 섹션별로 집계합니다.

| 구성 | 내용 |
|---|---|
| 엔티티 | `UserBehaviorLog` → `user_behavior_logs` (`id`, `session_id`, `member_id` NULL, `product_id` NULL, `event_type`, `section_name`, `dwell_ms`, `metadata_json`, `created_at`) |
| 이벤트 타입 | `section_impression` · `section_dwell_time` · `click_event` · `funnel_step` (`BehaviorEventType` enum이 허용값 검증) |
| 적재 API | `POST /api/analytics/events` — 단건 객체 / 객체 배열(배치) / `{"events":[...]}` 모두 허용, `Content-Type: application/json` 과 `sendBeacon(url, string)`의 `text/plain` 둘 다 수용. `eventType` 누락·미허용(400 `INVALID_EVENT_TYPE`), `section_dwell_time`의 `dwellMs` 누락(400 `DWELL_MS_REQUIRED`)·음수(400 `INVALID_DWELL_MS`), 빈 배치/100건 초과도 400으로 거절하고 부분 저장하지 않음 |
| 요약 API | `GET /api/analytics/summary?productId=...` — `section_name` 별 `impressions`(노출 수) · `avgDwellMs`(평균 체류 ms, 소수 1자리) · `clicks`(클릭 수) · `dwellSamples`. `productId` 생략 시 전체 상품 집계 |
| 회원 연결 | 클라이언트가 보낸 memberId는 신뢰하지 않고 **HTTP 세션에서 로그인 회원 ID를 채움**(비로그인은 `member_id = null`). `sessionId`가 없으면 HTTP 세션 ID로 대체 |
| 프론트 훅 | `static/js/behavior-tracker.js` (외부 라이브러리 없음) — `IntersectionObserver`로 `[data-track-section]` 요소 노출(10% 이상, 섹션당 1회 `section_impression`)과 체류 시간(벗어날 때/`pagehide`·`visibilitychange` 시 `section_dwell_time`)을 측정, 클릭 위임으로 `click_event`, `[data-track-funnel]` 폼 제출·상세 진입을 `funnel_step`으로 기록. 이벤트는 큐에 모아 **`navigator.sendBeacon`(실패 시 `fetch` keepalive)** 으로 비차단 배치 전송 |
| 상세 페이지 적용 | `templates/product/detail.html` — `<body data-product-id data-analytics-endpoint>` + `product_summary` / `purchase_actions`(로그인 시) / `product_reviews` 섹션과 `data-track-click`·`data-track-funnel="add_to_cart"` 속성, `behavior-tracker.js` 포함 |
| DB 설계 | append-only 로그. `member_id`/`product_id`는 FK 없이 값만 보관(고빈도 로그 쓰기가 상품·회원 삭제를 막지 않도록). 인덱스: `(product_id, created_at)`, `(product_id, event_type, section_name)`, `(session_id, created_at)`, `(event_type)` — `db/migration/V1__init.sql` 9번 테이블 |

**이벤트 흐름**
```
[상품 상세 /products/{id}]
  behavior-tracker.js: IntersectionObserver → 노출/체류, click 위임 → click_event, 폼 submit → funnel_step
        └─ 큐(최대 20건) → navigator.sendBeacon('/api/analytics/events', Blob json)  (없으면 fetch keepalive)
POST /api/analytics/events  → AnalyticsApiController → AnalyticsService(검증) → user_behavior_logs 저장 (200 {"accepted": n})
GET  /api/analytics/summary?productId=  → 섹션별 { impressions, clicks, dwellSamples, avgDwellMs }
```

---

## 4. 화면(Thymeleaf)

| URL | 설명 | 대응 MovieBox 화면 |
|---|---|---|
| `/products` | 상품 목록 (ShoppingMall `products.html` 계승) | — |
| `/products/{id}` | 상품 상세 + 리뷰 요약 + 섹션 행동추적(`behavior-tracker.js`) | 매점 상품 상세 |
| `/products/{id}/reviews` | 리뷰 목록: 베스트(고정) + 일반 목록, 검색/정렬/페이징 | `Notice.jsp` |
| `/reviews/{id}` | 리뷰 상세(조회수 +1), 수정/삭제/신고/도움돼요 | `NoticeDetail.jsp` |
| `/products/{id}/reviews/new` | 리뷰 작성 폼(구매확정 회원만) | `NoticeWrite.jsp` |
| `/reviews/{id}/edit` | 리뷰 수정 폼(작성자/관리자) | `NoticeEdit.jsp` |
| `/cart`, `/checkout` | 장바구니, 결제 화면 | `Cart.jsp`, `Payment.jsp` |
| `/orders/{id}/complete`, `/orders` | 주문 완료, 주문 내역 | `OrderComplete.jsp` |
| `/login`, `/signup` | 로그인/회원가입 | 회원 화면 |

## 5. REST API 요약

| 메서드 | 경로 | 인증 | 설명 |
|---|---|---|---|
| POST | `/api/auth/signup` | 공개 | 회원가입(BCrypt) |
| POST | `/api/auth/login` | 공개 | 로그인(세션) |
| GET | `/api/products`, `/api/products/{id}` | 공개 | 상품 목록/단건 |
| POST/PUT/DELETE | `/api/products`, `/api/products/{id}` | ADMIN | 상품 CRUD |
| GET | `/api/products/{productId}/reviews?page=&keyword=&sort=` | 공개 | 리뷰 목록(bestList/reviewList, 평균 별점) |
| POST | `/api/products/{productId}/reviews` | 로그인(구매확정자) | 리뷰 작성 |
| GET | `/api/reviews/{id}` | 공개 | 리뷰 상세(조회수 +1) |
| PUT/DELETE | `/api/reviews/{id}` | 작성자/ADMIN | 리뷰 수정/삭제 |
| POST | `/api/reviews/{id}/like` | 공개 | 도움돼요 +1 |
| POST | `/api/reviews/{id}/report` | 로그인 | 신고(스팸 제외) |
| PATCH | `/api/admin/reviews/{id}/best?value=` | ADMIN | 베스트 지정/해제 |
| POST | `/api/admin/reviews/{id}/hide`, `/restore` | ADMIN | 숨김/복구 |
| GET | `/api/cart` | 로그인 | 장바구니 조회 |
| POST/PATCH/DELETE | `/api/cart/items`, `/api/cart/items/{cartItemId}` | 로그인 | 장바구니 추가/수량 변경/삭제 |
| POST | `/api/orders` (`Idempotency-Key` 헤더 선택) | 로그인 | 장바구니→주문 생성(서버 금액 계산) |
| GET | `/api/orders`, `/api/orders/{id}` | 로그인 | 주문 목록/단건 |
| POST | `/api/orders/{id}/cancel` | 로그인 | 결제 전 주문 취소 |
| POST | `/api/payments/confirm` | 로그인 | 결제 승인(서버 금액 검증) |
| POST | `/api/analytics/events` | 공개(로그인 시 회원 연결) | 행동 이벤트 적재(단건/배치, sendBeacon text/plain 허용) |
| GET | `/api/analytics/summary?productId=` | 공개 | 섹션별 노출 수 / 평균 체류 ms / 클릭 수 집계 |
| GET | `/js/behavior-tracker.js` | 공개 | 상품 상세 행동추적 스니펫(IntersectionObserver + sendBeacon) |

## 6. 프로젝트 구조

```
atlas-shop/
├── build.gradle · settings.gradle · gradlew · gradlew.bat · gradle/wrapper/
├── docker-compose.yml
├── Dockerfile                  # 멀티스테이지 · non-root · healthcheck
├── .dockerignore
├── render.yaml                 # Render Blueprint(대안 경로)
├── .github/workflows/ci.yml    # MySQL 8.4 테스트 + 부팅 스모크 + 이미지 빌드 (저장소에는 추가 전)
├── docs/
│   ├── RUNBOOK.md              # 장애 대응·롤백·백업/복구·로그·알림
│   ├── DEPLOYMENT.md           # Railway/Render 배포 절차 + 무료 티어 한계
│   ├── MONITORING.md           # UptimeRobot 설정·알림·24시간 관찰 체크리스트
│   ├── ops-verification-2026-12-17.log # 운영 검증 로그(H2/실MySQL/prod 스모크)
│   ├── marketplace-architecture.md # 수수료 마켓플레이스 확장 청사진(§25: 9→17 테이블·복식부기 원장·지급 상태머신·법적 게이트)
│   ├── development-log.md      # 실제 개발/실행 과정 로그(실패 포함)
│   ├── test-run.log            # ./gradlew clean test 실제 출력
│   ├── app-run.log             # java -jar 실행 로그(시드 포함)
│   ├── smoke-test.log          # 실행 중 서버 대상 HTTP 스모크 테스트 로그
│   ├── analytics-smoke.log     # 행동추적 API/훅 라이브 스모크 테스트 로그
│   └── marketplace-baseline-test.log # 마켓플레이스 확장 착수 시점 clean test 재검증(30 PASSED)
└── src/
    ├── main/java/com/atlas/shop/
    │   ├── AtlasShopApplication.java
    │   ├── common/   ApiException, 예외 처리, 세션 상수/리졸버
    │   ├── config/   DataSeeder(데모 계정·상품·결제완료 주문)
    │   ├── member/   Member, Role, AuthService, DTO
    │   ├── product/  Product, ProductService, DTO
    │   ├── review/   ProductReview, ProductReviewRepository, ReviewService, DTO
    │   ├── cart/     CartItem, CartItemRepository, CartService, DTO
    │   ├── order/    Order, OrderItem, OrderStatus, OrderStatusHistory, Repository, OrderService, DTO
    │   ├── payment/  Payment, PaymentGateway, MockPaymentGateway, PaymentService, DTO
    │   ├── analytics/ UserBehaviorLog, BehaviorEventType, Repository, AnalyticsService, DTO
    │   ├── api/      REST 컨트롤러 7개 (AnalyticsApiController 포함)
    │   └── web/      Thymeleaf 화면 컨트롤러 6개 + TemplateFormat + GlobalModelAdvice
    ├── main/resources/
    │   ├── db/migration/V1__init.sql  # Flyway 스키마(9개 테이블)
    │   ├── application.properties · application-mysql.properties · application-prod.yml
    │   ├── static/css/app.css · static/js/behavior-tracker.js (행동추적 스니펫)
    │   └── templates/ (products, product/detail, review/{list,detail,form}, cart, checkout,
    │                   order/complete, orders, login, signup, error, fragments/header)
    └── test/java/com/atlas/shop/  통합 테스트 8개 클래스(34 테스트) + IntegrationTestSupport
```

## 7. 배포·운영 (Docker · CI · 모니터링)

데모 코드를 **"실제로 운영되는 서비스"** 수준으로 올리기 위한 장치들입니다.

| 산출물 | 역할 |
|---|---|
| `Dockerfile` / `.dockerignore` | 멀티스테이지(JDK21 빌드 → JRE21 런타임), **non-root(uid 10001)** 실행, `HEALTHCHECK`(readiness) |
| `.github/workflows/ci.yml` | ① MySQL 8.4 service container 로 테스트 34개 ② **빈 DB → Flyway → 부팅 스모크**(health·200·한글·404 JSON) ③ Docker 이미지 빌드 |
| `src/main/resources/application-prod.yml` | 환경변수만 받는 운영 설정, `ddl-auto=validate`, graceful shutdown, https 세션 쿠키, ECS JSON 로그 |
| `src/main/resources/db/migration/V1__init.sql` | Flyway 마이그레이션(= 스키마 단일 출처). 스키마 변경은 `V2__*.sql` 추가로만 |
| `render.yaml` | Render Blueprint (대안 경로 — 무료 Render 에는 MySQL 이 없어 외부 DB 필요) |
| `docs/RUNBOOK.md` · `docs/DEPLOYMENT.md` · `docs/MONITORING.md` | 장애 대응·롤백·백업/복구 / 배포 절차 / 업타임 모니터링 |

### 7-1. 운영 기본기 (검증됨)

| 기능 | 구현 | 확인 방법 |
|---|---|---|
| 헬스체크 분리 | `/actuator/health/liveness`(프로세스), `/actuator/health/readiness`(DB 포함) | 배포 후 readiness UP (실측 8~13초) |
| 요청 추적 | `RequestIdFilter` → MDC → 응답 헤더 `X-Request-Id` → 로그/오류응답 | 헤더 값과 로그 `requestId` 가 동일 |
| 구조화 로깅 | prod 는 ECS JSON 한 줄(`logging.structured.format.console=ecs`) | `{"log":{"level":...},"requestId":"...","message":"..."}` |
| 오류 응답 통일 | `ApiExceptionHandler`(API) · `ErrorPageHandler`(화면) · `PlatformErrorController`(404/405 등 컨테이너 단계) | `/api/unknown` → `{"code","message","requestId"}` 404 |
| 로그 레벨 원칙 | 4xx=`warn` 한 줄, 5xx=`error`+스택트레이스 | 알림·추적의 1차 신호 |
| 스키마 관리 | Flyway + `validate` (불일치 시 기동 실패) | 빈 DB 첫 기동에서 V1 적용, 재기동 시 재적용 없음 |
| 무중단 종료 | `server.shutdown=graceful`(20초) | SIGTERM 로그 |
| 시크릿 | 저장소·이미지에 없음. 환경변수만 (`DB_URL`/`DB_USERNAME`/`DB_PASSWORD`) | `git grep` 으로 비밀번호 미검출 |

### 7-2. 배포 상태 (정직 표기)

| 단계 | 상태 |
|---|---|
| 실 MySQL 8.4.0 으로 테스트 34개 | ✅ 검증 (2026-12-17, `docs/ops-verification-2026-12-17.log`) |
| 빈 DB → Flyway → prod 기동 → HTTP 200/404 JSON | ✅ 검증 (로컬, MySQL 8.4.0) |
| `docker build` · 컨테이너 실행 | ⚠️ 미검증 — 작업 환경에 docker 바이너리 없음. CI `docker-build` 잡에서 검증 |
| GitHub Actions 실행 | ⚠️ 실행 전(0회) — 워크플로 파일은 작성되어 있으나 저장소에는 아직 커밋하지 않았습니다 |
| 클라우드 실제 배포 URL | ⚠️ 계정 생성(사용자) 이후 — 절차는 `docs/DEPLOYMENT.md` |
| 업타임 모니터 | ⚠️ 배포 후 등록 — 절차는 `docs/MONITORING.md` |

---

## 8. 알려진 한계와 다음 단계

- **결제는 Mock PG**입니다. 토스페이먼츠 테스트 키 연동 시 `PaymentGateway` 구현체(`TossPaymentGateway`)를 추가하고 서버 환경변수의 시크릿 키로 승인 API를 호출하면 됩니다(시크릿 키는 저장소에 커밋하지 않음). 실결제는 사업자등록·PG 계약 이후.
- 로그인은 세션 기반 데모 인증입니다. 운영 전환 시 Spring Security 필터 체인, CSRF 보호, 세션 고정 방지, 로그인 시도 제한을 적용해야 합니다.
- 리뷰 사진은 파일명 메타데이터만 저장합니다. 실제 업로드/다운로드(`uploads/` 경로, 용량·확장자 검증)는 다음 단계.
- 결제 완료 주문의 부분/전체 환불, 쿠폰·배송지·배송 상태는 범위 밖입니다.
- 스키마는 `db/migration/V1__init.sql`(Flyway) 한 곳에서 관리합니다. 2026-12-17에 **실제 MySQL 8.4.0** 에서 `ddl-auto=validate` 로 기동해 엔티티↔테이블 일치를 확인했습니다(이전 문서의 "MySQL 미검증" 한계는 해소).
- 행동추적 스니펫(`behavior-tracker.js`)은 코드·정적 서빙·이벤트 적재/집계 API를 테스트/스모크로 검증했지만, 실제 브라우저에서 스크롤·체류·이탈 시점의 `IntersectionObserver`/`sendBeacon` 동작은 이 환경에 헤드리스 브라우저가 없어 자동 검증하지 못했습니다. 로컬에서 `/products/{id}`를 열고 DevTools Network의 `events` 요청으로 확인하면 됩니다.
- 행동 로그는 append-only 적재만 구현했습니다(보존 기간/파티셔닝/관리자 대시보드 화면은 다음 단계).
