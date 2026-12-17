# atlas-shop 개발 과정 기록 (실제 실행 로그, 실패 포함)

작성일: 2026-12-16 (Asia/Seoul) · 작업 환경: Linux workspace, JDK 미설치 상태에서 시작

## 1. 환경 준비 — JDK/Gradle 수동 확보

작업 시작 시 `java`, `javac`, `mvn`, `gradle` 모두 없었습니다.

- Temurin **JDK 21** (`21.0.13.1+2-LTS`) tarball을 Adoptium API에서 내려 `.local/tools/jdk21`에 압축 해제
  - `https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse`
- **Gradle 8.14.3** 배포본을 `.local/tools/gradle-dist`에 내려 사용하고, 프로젝트에는 `gradle wrapper --gradle-version 8.14.3`으로 wrapper를 생성했습니다.
- Maven Central / Gradle 배포 서버 접근 가능(의존성 해석 성공).
- 초기에는 JDK 17을 받아 build.gradle toolchain 17로 시작했으나, JDK 21 환경으로 통일하고 toolchain을 21로 변경했습니다.

## 2. Spring Boot 4.1.0 의존성 확인

`gradle dependencies --configuration runtimeClasspath` 실행 결과 실제 해석된 주요 버전:

- Spring Boot 4.1.0, Spring Framework 7.0.8 (`spring-webmvc` 7.0.8)
- Jackson 3.1.4 (`tools.jackson.core:jackson-databind`) — Boot 4의 기본 JSON
- Thymeleaf 3.1.5, Hibernate Validator 9.1.0, H2 2.4.240, MySQL Connector/J 9.7.0
- JUnit Jupiter 6.0.3, AssertJ 3.27.7, Mockito 5.23.0, spring-security-crypto 7.1.0

### 겪은 문제: Spring Boot 4의 MockMvc 자동설정 위치 변경
- `spring-boot-starter-test`만으로는 `AutoConfigureMockMvc` 클래스가 없었습니다(4.x에서 테스트 모듈 분리).
- Maven Central에서 `spring-boot-starter-webmvc-test:4.1.0` 존재 확인 후 `testImplementation`에 추가.
- 클래스 패키지가 `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`로 이동한 것을 jar 내부 검색으로 확인해 import에 반영했습니다.

## 3. 컴파일 실패 → 수정

1차 `compileJava` 실행 결과:

```
> Task :compileJava FAILED
/workspace/atlas-shop/src/main/java/com/atlas/shop/payment/PaymentService.java:89: error: toResponse(Order) is not public in OrderService; cannot be accessed from outside package
                        orderService.toResponse(order), PaymentDtos.PaymentResponse.from(payment), true);
                        ^
/workspace/atlas-shop/src/main/java/com/atlas/shop/payment/PaymentService.java:160: error: toResponse(Order) is not public in OrderService; cannot be accessed from outside package
                orderService.toResponse(order), PaymentDtos.PaymentResponse.from(payment), false);
                ^
2 errors
BUILD FAILED
```

- 원인: `OrderService.toResponse(Order)`을 package-private으로 두었는데, 다른 패키지(`com.atlas.shop.payment`)의 `PaymentService`에서 호출.
- 수정: `public OrderDtos.OrderResponse toResponse(Order order)`로 가시성 변경.
- 재실행: `BUILD SUCCESSFUL in 10s`.

## 4. 테스트 1차 실패 → 원인 분석/수정 → 전체 통과

1차 `gradle test` 실행 결과:

```
OrderPaymentFlowTest > 재고 부족/빈 장바구니/취소/권한 오류 처리 FAILED
    com.atlas.shop.common.ApiException at OrderPaymentFlowTest.java:399

24 tests completed, 1 failed
BUILD FAILED in 26s
```

실패 상세 (test-results XML):

```
com.atlas.shop.common.ApiException: 재고가 부족합니다. '재고 상품' 남은 수량: 1
	at com.atlas.shop.order.OrderService.createOrder(OrderService.java:75)
	at com.atlas.shop.IntegrationTestSupport.buyProduct(IntegrationTestSupport.java:102)
	at com.atlas.shop.OrderPaymentFlowTest.stockCartCancelAndAuthErrors(OrderPaymentFlowTest.java:399)
```

- 원인: 해당 테스트에서 앞선 실패 주문의 장바구니(수량 2)가 비워지지 않은 상태에서 상품 재고를 1로 줄였고,
  다음 구매(`buyProduct`)가 같은 회원의 기존 장바구니를 그대로 사용해 재고(1) < 수량(2)로 정상 거절된 것.
  애플리케이션 버그가 아니라 **테스트 시나리오 간 장바구니가 남아 있던 테스트 설정 문제**.
- 수정: 다음 구매 전에 `cartService.clear(buyer.getId())`로 장바구니를 비우도록 테스트 수정.
- 재실행: BUILD SUCCESSFUL.

## 5. 최종 테스트 실행 (실제 로그)

명령:
```bash
export JAVA_HOME=/workspace/.local/tools/jdk21
export GRADLE_USER_HOME=/workspace/.local/gradle-home
./gradlew --no-daemon clean test
```

결과 요약: **24 tests, 0 failed, BUILD SUCCESSFUL in 27s** (전체 로그: `docs/test-run.log`)

클래스별 결과:

| 클래스 | 테스트 수 | 실패 |
|---|---:|---:|
| `AtlasShopApplicationTests` | 1 | 0 |
| `AuthProductApiTest` | 2 | 0 |
| `OrderPaymentFlowTest` | 8 | 0 |
| `ReviewFlowTest` | 9 | 0 |
| `ReviewPageTemplateTest` | 2 | 0 |
| `ShopPageFlowTest` | 2 | 0 |
| **합계** | **24** | **0** |

전체 통과 목록(로그 발췌):

```
AtlasShopApplicationTests > contextLoads() PASSED
AuthProductApiTest > 회원가입 -> 로그인 -> 내 정보 -> 로그아웃, 중복 이메일 409, 잘못된 비밀번호 401 PASSED
AuthProductApiTest > 상품 CRUD: 조회는 공개, 등록/수정/삭제는 관리자만 (비로그인 401, 일반회원 403) PASSED
OrderPaymentFlowTest > 금액 변조(서버 금액과 불일치)는 400 PAYMENT_AMOUNT_MISMATCH로 거절되고 실패 이력이 남는다 PASSED
OrderPaymentFlowTest > 주문 생성 후 상품 가격이 바뀌어도 검증 기준은 주문 시점 스냅샷 금액이다 PASSED
OrderPaymentFlowTest > Cart -> Order -> Payment 승인: 서버 금액 계산·가격 스냅샷·재고 차감·장바구니 비움·상태 이력 PASSED
OrderPaymentFlowTest > 재고 부족/빈 장바구니/취소/권한 오류 처리 PASSED
OrderPaymentFlowTest > 결제 confirm 멱등성: 같은 paymentKey로 두 번 confirm해도 승인·재고 차감은 한 번만 PASSED
OrderPaymentFlowTest > 다른 주문에서 사용한 paymentKey는 재사용할 수 없다 (409) PASSED
OrderPaymentFlowTest > Idempotency-Key: 같은 키로 주문을 두 번 요청해도 주문은 하나만 생긴다 PASSED
OrderPaymentFlowTest > PG 승인 거절(fail_ 키) -> 402, 주문 PAYMENT_FAILED 이력 기록, 새 키로 재시도 성공 PASSED
ReviewFlowTest > 신고(reported)/숨김(hidden) 리뷰는 목록·베스트·상세에서 제외되고, 관리자 복구 시 다시 노출된다 PASSED
ReviewFlowTest > 같은 상품에 한 회원은 리뷰를 1건만 작성할 수 있다 (409 REVIEW_ALREADY_EXISTS) PASSED
ReviewFlowTest > 수정/삭제는 작성자 본인 또는 관리자만 가능하고, 비로그인은 401 PASSED
ReviewFlowTest > 구매확정 회원은 리뷰를 작성하고, 목록·상세(조회수 증가)·수정·삭제할 수 있다 PASSED
ReviewFlowTest > 리뷰 내용 1000자 초과는 400 PASSED
ReviewFlowTest > 구매(결제완료 PAID) 이력이 없는 회원은 리뷰 작성 403 REVIEW_BUYER_ONLY PASSED
ReviewFlowTest > 주문만 만들고 결제 전(PENDING_PAYMENT)이면 리뷰 작성 불가, 결제 승인 후에는 작성 가능 PASSED
ReviewFlowTest > 입력 검증: 별점 범위(1~5), 빈 내용, 잘못된 정렬, 없는 상품은 400/404 PASSED
ReviewFlowTest > 목록: 페이지당 10건 페이징, 키워드 검색(내용/작성자), 별점순·도움돼요순 정렬 PASSED
ReviewPageTemplateTest > 공지사항 템플릿 화면 흐름: 목록 -> 작성 -> 상세 -> 수정 -> 신고 -> 삭제 PASSED
ReviewPageTemplateTest > 구매 이력 없는 회원이 작성 폼에 접근하면 403 REVIEW_NOT_ALLOWED, 비로그인은 로그인으로 redirect PASSED
ShopPageFlowTest > 결제 화면에서 금액을 변조해 제출하면 서버 검증 실패(400) 오류 화면과 PAYMENT_FAILED 이력이 남는다 PASSED
ShopPageFlowTest > 화면 흐름: 로그인 폼 -> 상품 -> 장바구니 -> 결제 화면 -> 주문 완료 -> 주문 내역 PASSED
BUILD SUCCESSFUL in 27s
```

## 6. 실제 서버 기동 + HTTP 스모크 테스트 (실제 로그)

```bash
./gradlew --no-daemon bootJar
java -jar build/libs/atlas-shop-0.0.1-SNAPSHOT.jar --server.port=18080
```

기동 로그(`docs/app-run.log`):
```
Started AtlasShopApplication in 5.776 seconds (process running for 6.726)
[seed] members created: admin@atlas.shop / buyer@atlas.shop
[seed] products created: 4 items
[seed] buyer@atlas.shop paid order created for product '무선 이어폰'
```

`docs/smoke-test.log` 주요 결과:
1. `GET /products` → HTTP 200, 상품 4개 렌더링 확인
2. `POST /api/auth/login` (buyer@atlas.shop) → HTTP 200 `{"id":2,...,"role":"MEMBER"}`
3. `POST /api/cart/items` (productId=2, quantity=1) → HTTP 200, `totalAmount: 89000`
4. `POST /api/orders` — 요청 본문에 `{"amount":1,"totalAmount":1}` 조작해 보냄 → HTTP 201,
   **주문 총액은 서버 계산 `totalAmount: 89000`** (클라이언트 금액 무시 확인)
5. `POST /api/payments/confirm` with `amount:1` → **HTTP 400**
   `{"code":"PAYMENT_AMOUNT_MISMATCH","message":"결제 금액 검증 실패: 요청 1원 / 주문 금액 89000원"}`
6. `GET /api/orders/2` → `status: "PAYMENT_FAILED"`, history에 실패 이력 기록
7. `POST /api/payments/confirm` with `amount:89000` → HTTP 200, `order.status: "PAID"`
8. 같은 paymentKey 재전송 → HTTP 200, `idempotentReplay: true` (중복 승인 없음)
9. `POST /api/products/2/reviews` (결제완료 회원) → HTTP 201, `buyerVerified: true`
10. `GET /products/2/reviews` (Thymeleaf 화면) → HTTP 200, 리뷰 내용 렌더링 확인
11. 비구매 회원(admin)의 리뷰 작성 시도 → **HTTP 403 `REVIEW_BUYER_ONLY`**

## 7. 검증하지 못한 부분(정직하게 구분)

- **MySQL 8 컨테이너 실제 기동 검증은 하지 못했습니다(이 환경에 Docker 없음).**
  `docs/mysql-schema.sql`과 `docker-compose.yml`은 작성했고 H2(MySQL 호환 모드)에서 전체 JPA 스키마/테스트가 통과했지만,
  실제 MySQL에서 `docker compose up` + `SPRING_PROFILES_ACTIVE=mysql` 실행은 사용자 PC에서 확인이 필요합니다.
- 리뷰 사진의 실제 파일 업로드/다운로드(멀티파트 저장)는 구현하지 않았고 메타데이터 컬럼만 저장합니다.
- 토스페이먼츠 등 실제 PG 연동은 하지 않았습니다(목 PG만). 실결제는 사업자등록·PG 계약 후 별도.
- 브라우저 자동화 스크린샷은 이번 작업에서 만들지 않았고, MockMvc 화면 테스트와 curl 스모크로 렌더링/흐름을 검증했습니다.

---

## 8. Behavior Analytics 모듈 추가 (2026-12-16, 2차 확장)

### 추가한 것

| 파일 | 역할 |
|---|---|
| `analytics/BehaviorEventType.java` | `section_impression` / `section_dwell_time` / `click_event` / `funnel_step` 허용값 enum + 정규화(trim·소문자) |
| `analytics/UserBehaviorLog.java` | `user_behavior_logs` 엔티티(`id`, `session_id`, `member_id` NULL, `product_id` NULL, `event_type`, `section_name`, `dwell_ms`, `metadata_json`, `created_at`) |
| `analytics/UserBehaviorLogRepository.java` | `aggregateBySection` (섹션별 노출/클릭 수, 체류 샘플 수, 체류 합계를 한 쿼리로 집계), `countByProductId` |
| `analytics/AnalyticsService.java` | 단건/배치(배열, `{events:[...]}`) 이벤트 검증·적재, 섹션별 요약 집계(평균은 합계/샘플 수로 계산해 DB별 AVG 타입 차이 회피) |
| `analytics/AnalyticsDtos.java` | `IngestResponse`, `SectionSummary`, `SummaryResponse` |
| `api/AnalyticsApiController.java` | `POST /api/analytics/events` (JSON + `text/plain` sendBeacon 본문), `GET /api/analytics/summary?productId=` |
| `static/js/behavior-tracker.js` | `IntersectionObserver` + `navigator.sendBeacon` 기반 비차단 추적 스니펫(외부 라이브러리 없음) |
| `templates/product/detail.html` | `<body data-product-id data-analytics-endpoint>`, `data-track-section`(product_summary / purchase_actions / product_reviews), `data-track-click`, `data-track-funnel="add_to_cart"`, 스크립트 태그 |
| `docs/mysql-schema.sql` | 9번 테이블 `user_behavior_logs` DDL + 인덱스 4개 + CHECK 제약 |
| `test/AnalyticsFlowTest.java` | 행동추적 통합 테스트 6개 |

### 설계 판단

- **member_id / product_id 는 FK 없이 값만 저장**: append-only 고빈도 로그가 상품/회원 삭제를 막지 않게 하고, 로그 적재를 서비스 테이블 무결성과 분리했다.
- **memberId 는 세션에서만 채운다**: 클라이언트가 보낸 memberId 는 무시. 비로그인은 `member_id = null`.
- **sessionId 누락 시 HTTP 세션 ID 로 대체**: `session_id` 는 NOT NULL 유지.
- **검증 실패는 400 + 코드**: `INVALID_EVENT_TYPE`(누락/미허용), `DWELL_MS_REQUIRED`, `INVALID_DWELL_MS`, `EMPTY_EVENTS`, `TOO_MANY_EVENTS`(100건 초과), `INVALID_METADATA`, `METADATA_TOO_LONG`, `INVALID_REQUEST`(잘못된 JSON). 배치는 전부 검증 후 한 번에 저장하므로 부분 저장이 없다.
- **text/plain 도 수용**: `navigator.sendBeacon(url, string)` 은 Content-Type 을 `text/plain` 으로 보내므로, 같은 경로에 `consumes=text/plain` 매핑을 추가해 본문을 Jackson(`tools.jackson`)으로 파싱한다. Blob(`application/json`) 전송이 1순위.
- **상세 HTML 의 엔드포인트는 Thymeleaf `@{...}` 대신 리터럴 경로**: 스모크 테스트에서 Thymeleaf URL rewriting 이 첫 방문에 `;jsessionid=...` 를 붙이는 것을 확인해(`/api/analytics/events;jsessionid=...`) 리터럴 `/api/analytics/events` 로 고정했다.
- **테스트 격리**: `IntegrationTestSupport.cleanDatabase()` 에 `behaviorLogRepository.deleteAll()` 를 추가했다(기존 24 테스트 영향 없음).

### 테스트 결과 (실제 로그: `docs/test-run.log`)

```bash
export JAVA_HOME=/workspace/.local/tools/jdk21
export GRADLE_USER_HOME=/workspace/.local/gradle-home
./gradlew --no-daemon clean test
```

- **30 tests, 0 failed, 0 skipped, BUILD SUCCESSFUL** (기존 24 + 신규 `AnalyticsFlowTest` 6)
- `AnalyticsFlowTest`: 단건 적재(회원/비회원·sessionId 대체), 배치(배열/래퍼), sendBeacon text/plain, 검증 400(7종)과 미저장, 섹션별 요약 집계(상품별/전체/없는 상품·소수 1자리 반올림), 상세 페이지 추적 훅 + 트래커 배치→요약 반영

### 라이브 스모크 (실제 로그: `docs/analytics-smoke.log`)

`java -jar build/libs/atlas-shop-0.0.1-SNAPSHOT.jar --server.port=18082` 기동 후 curl:
1. `GET /products/1` → HTTP 200, `data-product-id="1"`, `data-track-section="product_summary"`, `data-track-section="product_reviews"`, `data-track-click="view_all_reviews"`, `/js/behavior-tracker.js` 확인
2. `GET /js/behavior-tracker.js` → HTTP 200, `text/javascript`, 9446 bytes
3. `POST /api/analytics/events` 단건 JSON(비로그인) → `{"accepted":1}`
4. `POST /api/analytics/events` `text/plain` 배치 3건(sendBeacon 방식) → `{"accepted":3}`
5. buyer 로그인 세션으로 배치 2건 → `{"accepted":2}` (세션의 회원 ID 로 적재)
6. 잘못된 `eventType:"page_scroll"` → HTTP 400 `INVALID_EVENT_TYPE`
7. `section_dwell_time` 에 `dwellMs` 누락 → HTTP 400 `DWELL_MS_REQUIRED`
8. `GET /api/analytics/summary?productId=1` → `totalEvents:6`, `product_summary {impressions:1, clicks:1, dwellSamples:1, avgDwellMs:1800.0}`, `product_reviews {impressions:1, clicks:0, dwellSamples:1, avgDwellMs:1202.0}`, `purchase_actions {clicks:0, avgDwellMs:0.0}`
9. `GET /api/analytics/summary` (전체) → 동일 6건 집계, `productId: null`
10. 이벤트 없는 `productId=999` → `totalEvents:0`, `sections:[]`

### 트래커 JS 동작 검증 (실브라우저 대신 JS 엔진 하네스)

이 환경에는 헤드리스 브라우저/Node가 없어, `behavior-tracker.js` 는 (1) `esprima` 로 문법 파싱, (2) Python `quickjs` 엔진에 최소 DOM 스텁(`IntersectionObserver`, `navigator.sendBeacon`, `Blob`, `sessionStorage`, `pagehide`/`visibilitychange` 리스너)을 붙여 실제 실행하는 방식으로 검증했다. 확인한 동작:

- 로드 직후 `funnel_step(product_view)` 1건이 큐에 들어가고 `setTimeout` flush 예약 (아직 전송 전)
- `product_summary` 50% 노출 → `section_impression` 1회(섹션당 1회, 재노출 시 중복 없음)
- 1234ms 뒤 벗어남 → `section_dwell_time dwellMs:1234`
- `data-track-click="add_to_cart"` 클릭 → `click_event {sectionName:"purchase_actions", target:"add_to_cart"}`
- `form[data-track-funnel="add_to_cart"]` submit → `funnel_step {step:"add_to_cart"}` + 즉시 `navigator.sendBeacon('/api/analytics/events', Blob(application/json))` 로 5건 배치 전송 (배열 JSON)
- `pagehide` → 보이던 `product_reviews` 체류 800ms 이벤트와 밀린 노출 이벤트를 배치로 즉시 전송
- `visibilitychange(hidden)` → 체류 400ms 확정·전송, `visible` 복귀 시 타이머 재개(600ms 후 `pagehide` 에서 600ms 기록)
- 250ms 미만 짧은 스크롤 통과는 `section_dwell_time` 을 보내지 않음

(하네스는 일회성 검증 스크립트로 저장소에는 포함하지 않았고, 결과만 여기에 남긴다. 실제 브라우저의 렌더링·스크롤 이벤트와의 통합은 로컬 브라우저 DevTools Network 확인이 필요하다.)
