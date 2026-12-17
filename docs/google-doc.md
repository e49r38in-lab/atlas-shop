# 템플릿 구조 완전 이해 & atlas-shop(ShoppingMall×MovieBox 통합) 실제 구현 기록

작성일: 2026-12-16 (Asia/Seoul)
작성 계정: Google Drive `e49r38in@gmail.com`
작업 위치: `/workspace/atlas-shop/` (Spring Boot 프로젝트)

> **한 줄 요약:** Google Drive의 **ShoppingMall**(상품 엔티티·REST CRUD 반제품) 위에, **MovieBox**에서 내가 맡았던 **공지사항 CRUD 템플릿**을 **상품 리뷰 모듈**로 그대로 옮기고, **매점 주문·결제 흐름(CartAdd → Cart → Payment → Order → OrderComplete)**을 **장바구니 → 주문 → 결제(목 PG)**로 구현했습니다. MovieBox 결제의 약점(클라이언트 amount를 그대로 저장)은 **서버 금액 검증·가격 스냅샷·Idempotency·상태 이력**으로 보완했습니다. 최종 테스트는 **24개 전부 통과(24/24, 0 failed)**, 실제 JAR 기동 후 HTTP 스모크 테스트까지 통과했습니다.

---

# Part 1. '템플릿(Template) 구조'가 정확히 뭔가요?

## 1-1. 붕어빵 틀로 이해하기

붕어빵을 만들 때 붕어빵 **틀**은 모양(머리, 꼬리, 눈, 지느러미)이 항상 같습니다. 하지만 속 재료는 **팥**일 수도, **슈크림**일 수도 있습니다. 틀은 그대로 두고 **재료(데이터)만 바꿔 끼우면** 결과물이 계속 찍혀 나옵니다.

프로그래밍의 **템플릿(Template)**도 똑같습니다.

- **틀** = 항상 반복되는 구조(화면 뼈대, 또는 코드의 역할 분담과 처리 순서)
- **재료** = 매번 달라지는 데이터(상품명, 리뷰 내용, 회원 이름, 금액 등)
- **굽는 행위** = 템플릿 엔진(Thymeleaf) 또는 스프링 MVC가 데이터를 틀에 채워 결과를 만드는 것

그런데 이 말은 실무에서 **두 가지 의미**로 쓰입니다. 여기서 둘을 섞으면 면접에서 "템플릿이 뭐냐"는 질문에 대답이 흔들리기 때문에 꼭 구분해 두는 게 좋습니다.

| 구분 | ① 화면 템플릿 (HTML Template) | ② CRUD 모듈 패턴 템플릿 (백엔드 구조) |
|---|---|---|
| 무엇인가 | HTML 뼈대에 `${목록}` 같은 구멍을 뚫어 두고, 서버가 데이터를 채워 완성 HTML을 만드는 파일 | "목록 → 상세 → 작성 → 수정 → 삭제"라는 반복되는 게시판/CRUD 기능을 정해진 계층(Controller → Service → DAO/Repository → DTO → View)으로 찍어내는 구조 |
| atlas-shop 예 | `templates/review/list.html`, `templates/product/detail.html` (Thymeleaf) | `ReviewPageController` → `ReviewService` → `ProductReviewRepository` → `ReviewDtos` → `review/*.html` |
| MovieBox 예 | `Notice.jsp`, `NoticeDetail.jsp`, `NoticeWrite.jsp`, `NoticeEdit.jsp` (JSP) | `NoticeController` → `NoticeService` → `NoticeDAO` → `NoticeDTO` → `notice` 테이블 |
| 비유 | 붕어빵 **틀의 모양 그 자체** — 구멍(변수)에 앙금을 채운다 | 붕어빵 **생산 공정 라인** — 재료 준비 → 굽기 → 포장 순서가 항상 같다 |
| 바뀌는 것 | `${reviewList}`에 들어가는 데이터 | 상품/리뷰/공지처럼 대상 도메인, 업무 규칙(권한·검증) |

**핵심:** 템플릿은 "그냥 복사해서 이름만 바꾸는 것"이 아닙니다. **반복되는 뼈대는 유지**하되, 도메인마다 다른 **규칙만 갈아 끼우는 것**입니다. 예를 들어 공지사항에서는 "관리자만 작성·수정·삭제"였던 규칙을, 리뷰에서는 "결제완료한 구매자만 1인 1건 작성, 수정·삭제는 작성자 본인/관리자"로 바꿔 끼웠습니다.

## 1-2. HTML/Thymeleaf 템플릿이란?

MovieBox는 **JSP**로 화면을 만들었습니다. JSP는 HTML 안에 `<% %>` 같은 자바 코드나 `<c:forEach>` 같은 JSTL 태그를 넣어 서버에서 실행한 뒤 HTML을 브라우저에 보냅니다. atlas-shop은 Spring Boot에 맞춰 **Thymeleaf**를 사용합니다. Thymeleaf는 HTML 파일에 `th:text`, `th:each`, `th:if`, `th:href` 같은 속성을 붙여 두면, 서버가 그 속성을 해석해 값을 채워 넣고 최종 HTML을 보내 줍니다. 브라우저에서 파일을 그냥 열어도 HTML 모양이 깨지지 않는다는 장점이 있습니다.

**MovieBox JSP (개념 예시)** — 공지 목록을 한 줄씩 반복

```
<c:forEach var="n" items="${noticeList}">
  <div>${n.title}</div>
</c:forEach>
```

**atlas-shop Thymeleaf** — 리뷰 목록을 한 줄씩 반복 (`templates/review/list.html`)

```
<div class="review-card" th:each="r : ${reviewList}">
  <strong th:text="${r.writerName()}">작성자</strong>
  <p th:text="${r.content()}">리뷰 내용</p>
</div>
```

- `${reviewList}` : Controller가 `Model`에 담아 준 리스트 (틀에 들어가는 재료)
- `th:each` : 리스트 길이만큼 카드 반복 (틀의 반복 구멍)
- `th:text` : 값을 HTML로 안전하게 이스케이프해서 출력 (XSS 방지)
- `th:if` : 조건부 렌더링 (예: 구매확정 배지 `th:if="${r.buyerVerified()}"`)
- `th:href="@{/reviews/{id}(id=${r.reviewId()})}"` : URL 생성

**동작 순서 (요청 → 응답)**

1. 브라우저: `GET /products/2/reviews` 요청
2. `ReviewPageController.list(...)`가 `ReviewService.list(...)`에서 데이터를 받아 `Model`에 `pinnedList`, `reviewList`, `page`, `totalPages`, `averageRating` 등을 담는다.
3. Spring이 Thymeleaf 템플릿(`review/list.html`)을 찾아 `Model` 값을 `${...}` 자리에 채운다.
4. 완성된 HTML을 브라우저에 응답한다.

즉, 화면 템플릿은 **"HTML 뼈대 + 데이터 구멍"**, Controller는 **"구멍에 들어갈 재료를 준비하는 곳"**이라고 생각하면 됩니다.

## 1-3. CRUD 모듈 패턴 템플릿이란?

게시판(공지사항)이든 상품 리뷰든 쇼핑몰 FAQ든, "글 목록/상세/작성/수정/삭제"는 **처리 순서와 역할 분담이 거의 같습니다.**

```
[브라우저]
   │  (URL 요청)
   ▼
Controller   ← 주소(URL)를 받아 어떤 기능인지 결정, 로그인/권한 확인, 입력값 받기
   │
   ▼
Service      ← 업무 규칙(여기서는 "구매한 회원만 리뷰 작성 가능", "신고된 리뷰는 숨김" 같은 규칙) + 트랜잭션
   │
   ▼
Repository / DAO  ← DB 쿼리 (SELECT/INSERT/UPDATE/DELETE)
   │
   ▼
Entity / Table   ← DB 테이블과 1:1로 대응하는 자바 객체
   │
   ▼
DTO + View Template ← 화면에 보여 줄 데이터 모양으로 바꿔 HTML 템플릿에 전달
```

**MovieBox 공지사항(내 담당 코드)의 7개 액션**이 이 템플릿의 전형입니다.

| MovieBox 공지사항 액션 | 하는 일 | atlas-shop 리뷰에서의 대응 |
|---|---|---|
| `/notice/Notice.do` (목록) | page(페이지당 10건), keyword 검색, totalPages, pinnedList(고정글) + noticeList(일반글) 조회 | `GET /products/{productId}/reviews` — page, keyword, sort, totalPages, bestList(베스트) + reviewList(일반) |
| `/notice/NoticeDetail.do` (상세) | id로 공지 조회, 조회수 먼저 +1, 첨부파일 메타 표시 | `GET /reviews/{id}` — 공개 리뷰 조회, 조회수 +1, 신고/숨김이면 404 |
| `/notice/NoticeWrite.do` (작성 폼) | 글쓰기 화면으로 이동 | `GET /products/{productId}/reviews/new` — 구매확정 회원만 접근, 아니면 403 |
| `/notice/NoticeWriteOk.do` (작성 처리) | 제목/작성자/내용/첨부파일/고정 여부를 DTO에 담아 INSERT 후 목록으로 redirect | `POST /products/{productId}/reviews` — 별점/내용/사진 메타 저장, 1인 1리뷰·구매검증 후 목록 redirect |
| `/notice/NoticeEdit.do` (수정 폼) | 기존 글을 id로 불러와 수정 화면에 채움 | `GET /reviews/{id}/edit` — 작성자/관리자만, 아니면 403 |
| `/notice/NoticeEditOk.do` (수정 처리) | 제목/내용/첨부/고정 여부 UPDATE 후 상세로 redirect | `POST /reviews/{id}` — 별점/내용 수정 후 상세로 redirect |
| `/notice/NoticeDeleteOk.do` (삭제 처리) | id로 DELETE 후 목록으로 redirect | `POST /reviews/{id}/delete` — DELETE 후 상품 리뷰 목록으로 redirect |

**요청 한 줄의 여정 (예: 리뷰 작성 버튼 클릭)**

```
POST /products/2/reviews (rating=5, content="배송이 빨라요")
  → ReviewPageController.writeOk()       : 로그인 확인, 폼 파라미터 받기
  → ReviewService.create()               : ① 상품 존재 확인 ② 별점 1~5·내용 검증
                                           ③ PAID 주문에 이 상품이 있는지 buyerVerified 검증
                                           ④ 이미 리뷰를 썼는지 1인 1리뷰 검증
  → ProductReviewRepository.save()       : product_review 테이블 INSERT
  → redirect:/products/2/reviews         : PRG 패턴(Post-Redirect-Get)으로 새로고침 중복 등록 방지
```

이렇게 같은 틀을 쓰면, 새 기능(예: 장바구니, FAQ)을 만들 때도 **URL·메서드·역할 분담을 재사용**하면서 **Service의 업무 규칙만 새로 작성**하면 됩니다. 이게 "템플릿 구조를 이해하고 있다"는 말의 실체입니다.

## 1-4. MovieBox 공지사항 ↔ atlas-shop 리뷰 1:1 매핑 표

| 항목 | MovieBox 공지사항 (내 담당) | → atlas-shop 상품 리뷰 | 파일 |
|---|---|---|---|
| 화면 Controller | `NoticeController` (`@WebServlet("/notice/*")`, switch로 7개 액션 분기) | `ReviewPageController` (Spring MVC `@GetMapping`/`@PostMapping` 7개 액션) + `ReviewApiController`(REST) | `web/ReviewPageController.java`, `api/ReviewApiController.java` |
| 서비스 | `NoticeService`: `getNoticeList`, `getNoticeCount`, `getNoticeDetail`, `getPinnedNoticeList`, `registerNotice`, `updateNotice`, `deleteNotice` | `ReviewService`: `list`, `detail`(조회수 +1), `create`, `update`, `delete`, `changeBest`, `hide`, `restore`, `report`, `like` | `review/ReviewService.java` |
| DAO | `NoticeDAO` (JDBC `PreparedStatement`, SQL 직접 작성, `LIMIT ? OFFSET ?`) | `ProductReviewRepository` (Spring Data JPA + JPQL, `Pageable`) | `review/ProductReviewRepository.java` |
| DTO | `NoticeDTO` (noticeId, title, content, writer, fileName, isPinned, viewCount, createdAt, updatedAt) | `ReviewDtos.ReviewResponse`, `ReviewListResponse` | `review/ReviewDtos.java` |
| 테이블 | `notice` | `product_review` | `review/ProductReview.java`, `docs/mysql-schema.sql` |
| PK | `notice_id` (AUTO_INCREMENT) | `review_id` (AUTO_INCREMENT) | — |
| 제목 | `title VARCHAR(200)` | 리뷰는 별도 제목 없이 `rating`(1~5) + `content` + `product_id`로 식별 | — |
| 내용 | `content TEXT` | `content VARCHAR(1000)` (검증: `@Size(max=1000)`) | — |
| 작성자 | `writer VARCHAR(50)` (문자열) | `member_id` FK → `member` (Member 엔티티 조인으로 작성자명 표시) | `member/Member.java` |
| 첨부파일 | `filename`, `filerealname` + `MultipartRequest` + `NoticeFileServlet` | `photo_filename`, `photo_realname` (메타데이터 우선 저장. 실제 파일 업로드/다운로드는 다음 단계로 명시) | `ProductReview.java` |
| 고정글 | `is_pinned` (0/1) → `pinnedList`로 상단 분리, 일반 목록은 `is_pinned=0`만 | `is_best` (boolean) → `bestList`로 상단 분리, 일반 목록은 `best=false`만 | `ProductReviewRepository.findBestList`, `searchGeneral` |
| 조회수 | `view_count`, 상세 조회 시 `increaseViewCount` | `view_count`, `ReviewService.detail()`에서 +1 (신고/숨김 리뷰는 404라 증가 없음) | `ReviewService.java` |
| 작성/수정/삭제 권한 | 관리자만 작성·수정·삭제 | 작성: **해당 상품을 결제완료(PAID)한 회원만 1건**(`buyerVerified`) · 수정/삭제: **작성자 본인 또는 관리자** · 베스트/숨김/복구: **관리자** | `ReviewService.java` |
| 1인 1글 제한 | 공지에는 없음 | `UNIQUE(product_id, member_id)` → 같은 상품에 회원당 리뷰 1건 (`409 REVIEW_ALREADY_EXISTS`) | `ProductReview.java` |
| 목록 페이징 | `page`(기본 1), `pageSize = 10`, `totalPages = ceil(total/pageSize)` | 동일 (`PAGE_SIZE = 10`, `PageRequest.of(page-1, 10)`) | `ReviewService.java` |
| 검색 | keyword → `title LIKE ? OR content LIKE ?` | keyword → `content LIKE ? OR member.name LIKE ?` (대소문자 무시) | `searchGeneral` JPQL |
| 정렬 | `notice_id DESC` | `recent`(최신순), `rating`(별점순), `likes`(도움돼요순) | `ReviewService.sortOf` |
| 스팸 처리 | 없음 | **`reported` / `hidden` 제외 필터**: 공개 목록·베스트·평균 별점·공개 수·상세(404)에서 모두 제외. 신고 즉시 `reported=true`, 관리자 `hide`, `restore`로 복구 | `ProductReviewRepository`, `ReviewService` |
| 추가 기능 | 없음 (공지) | 리뷰 평균 별점(`averageRating`), 공개 리뷰 수(`visibleReviewCount`), 도움돼요(`like_count`) | `ReviewService.list` |

**스팸 제외 필터의 실제 SQL(JPQL) 조건**

```
where r.product.id = :productId
  and r.best = false
  and r.hidden = false
  and r.reported = false
```

신고/숨김 리뷰는 일반 목록, 베스트 목록, 평균 별점(`avg(r.rating)`), 공개 수(`count(r)`) 어디에도 들어가지 않습니다. 관리자가 복구(`restore`)하면 `hidden=false, reported=false`가 되어 다시 나타납니다.

## 1-5. 면접에서 이렇게 말하면 좋은 3줄

1. "템플릿은 **반복되는 구조(틀)에 데이터만 갈아 끼우는 것**이고, 코드에서는 ① Thymeleaf/HTML 화면 템플릿과 ② Controller–Service–Repository–DTO–View로 이어지는 CRUD 모듈 패턴 템플릿 두 가지로 나뉩니다."
2. "MovieBox에서 제가 담당한 **공지사항의 7개 액션 구조**를 그대로 가져와, atlas-shop의 **상품 리뷰**에 적용했습니다. URL·역할 분담·페이징·검색은 유지하고, 업무 규칙만 **구매확정 회원 1인 1리뷰, 신고/숨김 스팸 제외**로 바꿨습니다."
3. "틀을 복사만 한 게 아니라, **권한·검증 규칙을 서비스 계층에 분리**해 넣었고, 같은 규칙을 **통합 테스트 24개**로 증명했습니다."

---

# Part 2. 실제 구현 과정 전체 기록

## 2-0. 결과 한눈에 보기

| 항목 | 결과 |
|---|---|
| 프로젝트 위치 | `/workspace/atlas-shop/` |
| 기술 스택 | Java 21 (Gradle toolchain 21), **Spring Boot 4.1.0** (Spring Framework 7.0.8), Gradle 8.14.3, Spring Web MVC, Spring Data JPA, Thymeleaf, Bean Validation, spring-security-crypto(BCrypt), H2(기본·테스트), MySQL Connector/J + MySQL 8 프로필 |
| 소스 규모 | `src/` 아래 78개 파일, 약 5,586줄 (Java 54개, Thymeleaf 템플릿 13개, 테스트 Java 7개 포함) |
| 테스트 | **`24 tests, 0 failed`** — `./gradlew clean test` → `BUILD SUCCESSFUL in 27s` (2026-12-16 실제 실행) |
| 실제 기동 | `bootJar` → `java -jar` → `Started AtlasShopApplication in 5.776 seconds`, 시드 데이터 생성 확인 |
| HTTP 스모크 | 로그인 → 장바구니 → 주문(서버 금액 89,000원, 클라이언트 1원 무시) → 변조 결제 400 거절 → 정상 결제 200 PAID → 멱등 재전송 `idempotentReplay=true` → 리뷰 작성 201 → 화면 200 → 비구매자 403 |
| 검증 한계 | **MySQL 8 컨테이너 실제 기동은 이 환경에 Docker가 없어 미검증** (DDL·docker-compose 작성, H2 MySQL 모드로 테스트). 실제 토스페이먼츠 연동·리뷰 사진 실제 업로드·환불은 미구현. 아래 2-7에 명시 |
| 실제 로그 파일 | `atlas-shop/docs/test-run.log`, `atlas-shop/docs/smoke-test.log`, `atlas-shop/docs/app-run.log`, `atlas-shop/docs/development-log.md` |

## 2-1. 작업 환경 — JDK가 없어서 직접 확보

작업 시작 시 이 환경에는 `java`, `javac`, `mvn`, `gradle`이 모두 없었습니다(`/usr/lib/jvm` 없음). 그래서:

1. Adoptium API에서 **Temurin JDK 21** tarball(`21.0.13.1+2-LTS`)을 받아 `/workspace/.local/tools/jdk21`에 압축 해제
2. **Gradle 8.14.3** 배포본을 `/workspace/.local/tools/gradle-dist`에 내려 사용
3. `gradle wrapper --gradle-version 8.14.3`으로 프로젝트에 `gradlew`, `gradlew.bat`, `gradle/wrapper/*` 생성 → 사용자 PC에서는 JDK 21만 있으면 `./gradlew`로 바로 빌드 가능
4. Maven Central·Gradle 배포 서버 접근은 정상이어서 의존성 해석·다운로드 성공

> 실제로 JDK 21 tarball 약 208MB, Gradle 배포본 약 137MB를 내려받았고, `gradle dependencies`로 Spring Boot 4.1.0 의존성이 정상 해석되는 것을 확인한 뒤 구현을 시작했습니다.

## 2-2. Drive `ShoppingMall`에서 무엇을 가져왔고, 무엇을 바꿨나

**가져온 것 (Drive `아틀라스_backup/ShoppingMall` 반제품)**

| ShoppingMall 원본 | atlas-shop에서의 처리 |
|---|---|
| `build.gradle` (Spring Boot 4.1.0, Java toolchain, JPA/Web/H2/Thymeleaf/Test) | 플러그인·버전 체계를 그대로 계승. toolchain 17 → 21, `spring-boot-starter-validation`, `spring-security-crypto`, MySQL Connector/J, `spring-boot-starter-webmvc-test`(Boot 4 MockMvc용) 추가 |
| `DemoApplication` (`com.example.demo`) | 패키지 `com.atlas.shop`으로 정리, `AtlasShopApplication`으로 이름 변경 |
| `Product` 엔티티 (id, name, price) | `Product`로 확장: `description`, `category`, `stock`, `imageUrl`, `createdAt`, `updatedAt` 추가, 가격 `int` → `long` |
| `ProductRepository` | 그대로 JpaRepository → 이름 검색 메서드 추가 |
| `ProductController` REST 5개 (`POST/GET/PUT/DELETE /products`) | `/api/products`로 이동, 입력 검증(`@Valid`), **등록·수정·삭제는 관리자만** (`ADMIN_ONLY` 403), 응답 DTO 분리 |
| `User` / `UserRepository` / `UserController` (`POST /signup`, 평문 비밀번호) | `Member` / `MemberRepository` / `AuthService` / `AuthApiController`로 교체: 비밀번호 **BCrypt 해시**, `role`(MEMBER/ADMIN), 로그인·로그아웃·내 정보 API + Thymeleaf 로그인/회원가입 화면, 중복 이메일 409 |
| `HomeController` (`GET /shop` → `products.html` 한 줄) | `ProductPageController` (`/` → `/products` redirect, 상품 목록·상세 화면) |
| `LoginController` (`@Controller` 안에 서블릿 `doPost` 잔재 + import 누락 + `login.jsp` redirect → **컴파일 불가 상태**) | 삭제하고 `AuthPageController`로 새로 작성 (세션 로그인, `login.html`/`signup.html`) |
| `application.properties` (`jdbc:h2:mem:testdb`, `ddl-auto=create`, H2 콘솔) | H2 in-memory(`MODE=MySQL`, `ddl-auto=create`) 유지. + `application-mysql.properties`(MySQL 8 프로필, `ddl-auto=update`), `application-test.properties`(테스트용 별도 H2 DB) 추가 |
| 없던 것: 리뷰, 장바구니, 주문, 결제, 관리자 권한, 입력 검증, 이미지, 실제 DB, 테스트 | 전부 새로 구현 (아래 2-3, 2-4) |

**정리:** ShoppingMall은 "상품 엔티티 + CRUD REST 뼈대"까지만 있는 반제품이었고, GitHub의 Node/Express `atlas`는 문법 오류·라우트 누락이 있어 사용하지 않았습니다(기존 조사 문서 `research/atlas-shopping-mall-plan.md` 결론 유지).

## 2-3. MovieBox 공지사항 틀로 리뷰를 붙인 과정

### 2-3-1. 테이블 `product_review`

`src/main/java/com/atlas/shop/review/ProductReview.java` / `docs/mysql-schema.sql`

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `review_id` | BIGINT PK AI | `notice_id` 대응 |
| `product_id` | BIGINT FK → product | 리뷰 대상 상품 |
| `member_id` | BIGINT FK → member | `notice.writer` 대응, 작성자 회원 |
| `rating` | INT 1~5 | 별점 (공지에는 없던 리뷰 고유 필드) |
| `content` | VARCHAR(1000) | `notice.content` 대응 |
| `photo_filename` / `photo_realname` | VARCHAR(255) | `notice.filename` / `filerealname` 대응 (사진 메타데이터) |
| `is_best` | boolean | `notice.is_pinned` 대응, 베스트 리뷰 |
| `buyer_verified` | boolean | 구매확정(PAID 주문 보유) 회원이 작성했는지 |
| `view_count` | INT | `notice.view_count` 대응, 상세 조회 시 +1 |
| `like_count` | INT | 도움돼요 수 |
| `reported` | boolean | 신고됨 → 스팸 제외 |
| `hidden` | boolean | 관리자 숨김 → 스팸 제외 |
| `created_at` / `updated_at` | DATETIME | `notice.created_at/updated_at` 대응 |

제약: `UNIQUE(product_id, member_id)` (`uk_product_member`) — 1인 1리뷰. MySQL DDL에는 `CHECK (rating BETWEEN 1 AND 5)`도 명시.

### 2-3-2. Repository — NoticeDAO의 SQL을 Spring Data JPA로

`ProductReviewRepository`의 메서드가 `NoticeDAO`의 SQL을 1:1로 대체합니다.

| NoticeDAO (MovieBox) | ProductReviewRepository (atlas-shop) |
|---|---|
| `getNoticeList(keyword, page)` — `WHERE is_pinned=0 AND (title LIKE ? OR content LIKE ?) ORDER BY notice_id DESC LIMIT ? OFFSET ?` | `searchGeneral(productId, keyword, Pageable)` — JPQL `best=false`, `hidden=false`, `reported=false`, keyword는 `content`/`member.name`, 정렬은 Pageable(`createdAt DESC` 등) |
| `getNoticeCount(keyword)` | `Page.getTotalElements()` + `countVisible(productId)` (`hidden=false, reported=false` 전체 수) |
| `getPinnedNoticeList()` — `WHERE is_pinned=1` | `findBestList(productId)` — `best=true, hidden=false, reported=false` |
| `getNoticeById(id)` + `increaseViewCount(id)` | `findDetailById(id)` + `review.increaseViewCount()` (`ReviewService.detail`) |
| `insertNotice` / `updateNotice` / `deleteNotice` | JPA `save()` / 엔티티 `edit()` 변경 감지(dirty checking) / `delete()` |
| — | `averageRating(productId)` — `avg(r.rating)`, visible만 |
| — | `findRecentVisible(productId, Pageable)` — 상품 상세 화면용 최신 3건 |

### 2-3-3. Service의 업무 규칙 (공지 템플릿과 달라진 부분)

`ReviewService`

1. **목록 `list(productId, page, keyword, sort)`**
   - `page`는 1 이상, `pageSize = 10`, `totalPages = ceil(totalCount / 10)`
   - `sort`: `recent`(기본)·`rating`·`likes` 외 값은 `400 INVALID_SORT`
   - `bestList`(고정 베스트), `reviewList`(일반), `averageRating`(소수 1자리 반올림), `visibleReviewCount` 반환
2. **상세 `detail(reviewId)`**: `reported` 또는 `hidden`이면 `404 REVIEW_NOT_FOUND` (조회수 증가 전에 차단), 공개 리뷰만 `viewCount + 1`
3. **작성 `create(memberId, productId, request)`**
   - 상품 존재 확인(404)
   - 별점 1~5, 내용 1~1000자 검증(400)
   - **buyerVerified**: `OrderItemRepository.countPaidPurchaseOfProduct(memberId, productId, OrderStatus.PAID) > 0`
     - `PAID` 주문의 `order_items`에 해당 상품이 있어야 함
     - `PENDING_PAYMENT`, `PAYMENT_FAILED` 주문만 있으면 `403 REVIEW_BUYER_ONLY`
   - 중복 리뷰: `existsByProductIdAndMemberId` → `409 REVIEW_ALREADY_EXISTS`
   - 저장 시 `buyerVerified = true`, `rating`, `content`, 사진 메타
4. **수정 `update(actorId, admin, reviewId, request)` / 삭제 `delete`**
   - 작성자 본인 또는 관리자만 가능, 아니면 `403 REVIEW_NOT_AUTHOR`
   - 비로그인은 `401 LOGIN_REQUIRED`
5. **신고 `report(memberId, reviewId)`**
   - 본인 리뷰 신고 불가(`400 CANNOT_REPORT_OWN_REVIEW`)
   - `reported = true` → 즉시 공개 목록/상세/평균에서 제외
6. **관리자 기능**: `changeBest(reviewId, best)`, `hide(reviewId)` (`hidden=true`), `restore(reviewId)` (`hidden=false, reported=false`)
7. **좋아요 `like(reviewId)`**: 공개 리뷰만 `likeCount + 1`
8. **작성 가능 여부 `canWrite(memberId, productId)`**: 구매확정 && 아직 리뷰 없음 → 화면의 "리뷰 작성" 버튼 제어

> MovieBox 팀원이 맡았던 리뷰 코드(`ReviewDAO` 등)는 **복사하지 않았습니다.** "1인 1리뷰", "예매(구매)한 회원만 작성"이라는 규칙만 가져와 Spring Data JPQL로 새로 구현했습니다. 이 프로젝트의 리뷰 모듈은 내가 담당한 **공지사항 템플릿**에서 출발한 것입니다.

### 2-3-4. 리뷰 API (REST + Thymeleaf 화면)

**REST API**

| 메서드 | 경로 | 권한 | 응답/특징 |
|---|---|---|---|
| GET | `/api/products/{productId}/reviews?page=&keyword=&sort=` | 공개 | `ReviewListResponse` (bestList, reviewList, page, totalPages, averageRating, visibleReviewCount) |
| POST | `/api/products/{productId}/reviews` | 로그인 + 구매확정 | 201 `ReviewResponse` (buyerVerified=true) |
| GET | `/api/reviews/{id}` | 공개 | 200 상세(조회수 +1), reported/hidden은 404 |
| PUT | `/api/reviews/{id}` | 작성자/ADMIN | 200 수정 |
| DELETE | `/api/reviews/{id}` | 작성자/ADMIN | 204 |
| POST | `/api/reviews/{id}/like` | 공개 | 200 likeCount +1 |
| POST | `/api/reviews/{id}/report` | 로그인 | 200 reported=true |
| PATCH | `/api/admin/reviews/{id}/best?value=true\|false` | ADMIN | 200 |
| POST | `/api/admin/reviews/{id}/hide` | ADMIN | 200 hidden=true |
| POST | `/api/admin/reviews/{id}/restore` | ADMIN | 200 hidden=false, reported=false |

**Thymeleaf 화면 (MovieBox JSP 액션과 1:1)**

| 화면 URL | 템플릿 | 대응 JSP |
|---|---|---|
| `GET /products/{productId}/reviews` | `review/list.html` | `Notice.jsp` (pinnedList + noticeList + page/totalPages/keyword) |
| `GET /reviews/{id}` | `review/detail.html` | `NoticeDetail.jsp` |
| `GET /products/{productId}/reviews/new` | `review/form.html` | `NoticeWrite.jsp` |
| `POST /products/{productId}/reviews` | → redirect 목록 | `NoticeWriteOk.do` |
| `GET /reviews/{id}/edit` | `review/form.html` | `NoticeEdit.jsp` |
| `POST /reviews/{id}` | → redirect 상세 | `NoticeEditOk.do` |
| `POST /reviews/{id}/delete` | → redirect 목록 | `NoticeDeleteOk.do` |
| `POST /reviews/{id}/report` / `like` | → redirect | (스팸 필터/좋아요 확인용) |

**리뷰 오류 코드**

| HTTP | 코드 | 상황 |
|---:|---|---|
| 400 | `VALIDATION_ERROR` | 별점 0·6, 내용 공백, 1000자 초과 등 Bean Validation 실패 |
| 400 | `INVALID_SORT` | recent/rating/likes 외 정렬값 |
| 400 | `CANNOT_REPORT_OWN_REVIEW` | 본인 리뷰 신고 |
| 401 | `LOGIN_REQUIRED` | 비로그인 작성·수정·삭제·신고 |
| 403 | `REVIEW_BUYER_ONLY` | 결제완료(PAID) 주문 이력 없는 회원의 작성 시도 |
| 403 | `REVIEW_NOT_AUTHOR` | 타인의 리뷰 수정/삭제 시도 |
| 403 | `REVIEW_NOT_ALLOWED` | 화면 작성 폼에 구매 이력 없음/이미 작성함 |
| 403 | `ADMIN_ONLY` | 관리자 API를 일반 회원이 호출 |
| 404 | `REVIEW_NOT_FOUND` | 없는 리뷰 또는 reported/hidden으로 가려진 리뷰 |
| 409 | `REVIEW_ALREADY_EXISTS` | 같은 상품에 두 번째 리뷰 작성 |

## 2-4. 주문·결제 흐름(Cart → Payment → Order → OrderComplete)과 서버 금액 검증

### 2-4-1. MovieBox 매점 흐름을 그대로 옮기되 약점을 보완

| 단계 | MovieBox (내 담당 코드) | atlas-shop 구현 | 보완한 점 |
|---|---|---|---|
| 1. 담기 | `/store/CartAdd.do` — 세션 `Map<Integer,Integer>` 상품ID→수량 | `POST /api/cart/items` / 화면 `POST /cart/add` → `cart_items` 테이블 (member_id, product_id UNIQUE) | 기기 간 유지(회원별 DB), 재고 검증(`OUT_OF_STOCK`), 수량 1~99 |
| 2. 장바구니 | `/store/Cart.do` — `cartItems`, `cartTotal` 계산 | `GET /api/cart` / 화면 `GET /cart` → `CartService.getCart` | 서버가 상품 테이블 가격으로 합계 계산 |
| 3. 결제 화면 | `/store/Payment.do` — 로그인·장바구니 확인 후 `Payment.jsp` | 화면 `GET /checkout` — `CartDtos.CartResponse`, `checkoutKey`(idempotencyKey), `paymentKey`를 렌더링 | 서버 계산 금액을 미리보기로 표시, 실제 검증은 confirm에서 다시 수행 |
| 4. 주문 저장 | `/store/Order.do` — 세션 cart를 `store_orders`/`store_order_items`에 INSERT, `order_status='주문완료'` | `POST /api/orders` (또는 화면 `POST /checkout` 내부) → `orders`/`order_items`/`order_status_history` INSERT, 상태 `PENDING_PAYMENT` | 주문번호(`ORD-yyyyMMddHHmmss-XXXXXXXX`), `Idempotency-Key`, **주문 시점 가격 스냅샷**, 상태 이력, `@Version` 낙관적 락 |
| 5. 결제 승인 | `PaymentController`(`/api/bookings/payment-complete`) — 클라이언트가 보낸 `amount`를 그대로 받아 저장(검증 없음) | `POST /api/payments/confirm` → `PaymentService.confirm` | **서버 금액 검증(요청 amount vs 주문.total_amount)**, `paymentKey` 멱등성, 재고 재확인, 실패 이력, `PaymentGateway` 추상화(현재 Mock PG) |
| 6. 완료 | `OrderComplete.jsp` | 화면 `GET /orders/{id}/complete` (`order/complete.html`) + 주문 내역 `GET /orders` | 주문/결제/상태 이력 표시 |

### 2-4-2. 주문 관련 테이블

| 테이블 | 주요 컬럼 | 역할 |
|---|---|---|
| `cart_items` | `cart_item_id`, `member_id`, `product_id`, `quantity`, `created_at`, `updated_at`, UNIQUE(member_id, product_id) | 회원별 장바구니 (MovieBox 세션 Map 대체) |
| `orders` | `order_id`, `order_no`(UNIQUE), `member_id`, `total_amount`(서버 계산), `status`(PENDING_PAYMENT / PAYMENT_FAILED / PAID / CANCELLED), `idempotency_key`(회원별 UNIQUE), `payment_key`, `paid_at`, `created_at`, `updated_at`, `version` | 주문 헤더. `store_orders` 확장 |
| `order_items` | `order_item_id`, `order_id`, `product_id`, `product_name`, `unit_price`, `quantity`, `line_amount` | 주문 상품 스냅샷. 상품명·단가가 주문 후 바뀌어도 이 값은 고정 (`store_order_items` 대응 + `line_amount`) |
| `order_status_history` | `history_id`, `order_id`, `from_status`, `to_status`, `reason`, `changed_at` | 모든 상태 전이/실패 사유 기록 |
| `payments` | `payment_id`, `order_id`, `payment_key`(UNIQUE), `provider`, `method`, `amount`, `status`(APPROVED / FAILED), `created_at`, `approved_at` | 결제 시도 기록. 한 주문에 실패 후 재시도 가능하므로 order와 N:1 |

### 2-4-3. 상태 전이표

| 현재 상태 | 사건 | 다음 상태 | 기록되는 이력 | 부수 효과 |
|---|---|---|---|---|
| (없음) | `POST /api/orders` 성공 | `PENDING_PAYMENT` | `null → PENDING_PAYMENT` "주문 생성(장바구니 → 주문, 서버 금액 계산)" | `order_items` 스냅샷 저장 |
| `PENDING_PAYMENT` / `PAYMENT_FAILED` | confirm 요청 `amount ≠ order.total_amount` | `PAYMENT_FAILED` | `from → PAYMENT_FAILED` "결제 금액 검증 실패: 요청 X원 / 주문 금액 Y원" | `payments`에 FAILED 기록, 재고/장바구니 유지 |
| `PENDING_PAYMENT` / `PAYMENT_FAILED` | 재고 부족 | `PAYMENT_FAILED` | `from → PAYMENT_FAILED` "재고 부족으로 결제 실패…" | `payments` FAILED |
| `PENDING_PAYMENT` / `PAYMENT_FAILED` | PG 승인 거절 (`fail_` 키) | `PAYMENT_FAILED` | `from → PAYMENT_FAILED` "PG 승인 거절: …" | `payments` FAILED, 재고 유지 |
| `PENDING_PAYMENT` / `PAYMENT_FAILED` | 금액 일치 + PG 승인 | `PAID` | `from → PAID` "결제 승인 완료 (MOCK, paymentKey=…)" | `payments` APPROVED, 재고 차감, 장바구니 비움, `paid_at` 설정 |
| `PENDING_PAYMENT` / `PAYMENT_FAILED` | `POST /api/orders/{id}/cancel` | `CANCELLED` | `from → CANCELLED` "사용자 요청으로 주문 취소" | — |
| `PAID` | 취소 시도 | (변경 없음) | — | `409 ORDER_ALREADY_PAID` (환불은 별도 범위) |

### 2-4-4. 서버 금액 검증 — MovieBox의 약점을 어떻게 고쳤나

**MovieBox의 문제:** `booking/PaymentController`는 `/api/bookings/payment-complete`에서 클라이언트가 보낸 `amount`를 그대로 받아 예매 레코드에 저장했습니다. 즉, 클라이언트가 1원이라고 보내면 1원으로 저장될 수 있었습니다.

**atlas-shop의 해법 (`PaymentService.confirm`, `OrderService.createOrder`)**

1. **주문 생성 시 서버가 가격을 계산한다.** `POST /api/orders`는 요청 본문의 `totalAmount`, `amount`, `price` 같은 값을 아예 읽지 않고 무시합니다(컨트롤러 시그니처가 `Map<String,Object> ignoredClientBody`). `OrderService.createOrder`는 장바구니 상품의 `product.getPrice()`로 `totalAmount`를 계산하고, `order_items`에 `product_name`, `unit_price`, `line_amount`를 **스냅샷**으로 저장합니다.
2. **결제 confirm 시 서버가 다시 대조한다.** `PaymentService.confirm`은 주문을 DB에서 다시 읽어 `request.amount() != order.getTotalAmount()`이면 `400 PAYMENT_AMOUNT_MISMATCH`로 거절합니다.
   - 메시지 예: `"결제 금액 검증 실패: 요청 1000원 / 주문 금액 10000원"`
   - 거절 시 주문은 `PAYMENT_FAILED`로 바뀌고, 실패 이력·`payments` FAILED 레코드가 남습니다. 재고 차감·장바구니 비움은 일어나지 않습니다.
   - 실패한 `paymentKey`는 재사용 불가(`409 PAYMENT_KEY_ALREADY_USED`). 새 키와 올바른 금액으로 재시도하면 `PAYMENT_FAILED → PAID`가 가능합니다.
3. **주문 후 상품 가격이 바뀌어도 기준은 스냅샷 금액이다.** 테스트 `priceSnapshotIsUsedForVerification`에서 주문(10,000원) 후 상품 가격을 99,999원으로 바꾸고 99,999원으로 결제 시도 → 400 거절, 10,000원으로 결제 → 승인되고 `order_items.unitPrice`는 10,000원 유지됨을 확인했습니다.
4. **이중 방어: 멱등성**
   - 주문 생성 `Idempotency-Key` 헤더: `orders(member_id, idempotency_key)` UNIQUE. 같은 회원이 같은 키로 다시 요청하면 기존 주문을 그대로 반환(HTTP 200, 새 주문 생성 안 함). 다른 회원은 같은 키 문자열을 써도 자기 주문이 새로 생김(회원별 키).
   - 결제 `paymentKey` UNIQUE: 같은 `paymentKey`로 confirm을 반복하면 기존 승인 결과를 `idempotentReplay=true`로 반환. 결제 레코드 1개, 재고 차감 1회, PAID 이력 1개만 생김. 다른 주문에 그 키를 재사용하면 `409 PAYMENT_KEY_ALREADY_USED`. 이미 PAID인 주문에 다른 키로 결제하면 `409 ORDER_ALREADY_PAID`.
5. **PG 추상화**: `PaymentGateway` 인터페이스(`approve(PaymentApprovalCommand)` → `PaymentApproval`). 현재 `MockPaymentGateway`(provider `MOCK`, `paymentKey`가 `fail_`로 시작하면 `402 PAYMENT_DECLINED` 시뮬레이션). 토스페이먼츠 테스트 키로 전환할 때는 이 인터페이스 구현체만 `TossPaymentGateway`로 바꾸고 시크릿 키는 서버 환경변수로만 두면 됩니다.

**API 사용 예 (실제 스모크 테스트에서 가져온 값)**

```
POST /api/orders
  Header: Idempotency-Key: smoke-1
  Body: {"amount":1,"totalAmount":1}          ← 클라이언트 조작 시도
  → HTTP 201
    {
      "orderId": 2,
      "orderNo": "ORD-20261216204251-529215C0",
      "status": "PENDING_PAYMENT",
      "totalAmount": 89000,                    ← 서버가 상품 가격(89,000원)으로 계산
      "items": [{"productName":"기계식 키보드","unitPrice":89000,"quantity":1,"lineAmount":89000}],
      "history": [{"fromStatus":null,"toStatus":"PENDING_PAYMENT","reason":"주문 생성(장바구니 -> 주문, 서버 금액 계산)"}]
    }

POST /api/payments/confirm
  Body: {"orderId":2,"paymentKey":"smoke_bad_key","amount":1}
  → HTTP 400 {"code":"PAYMENT_AMOUNT_MISMATCH","message":"결제 금액 검증 실패: 요청 1원 / 주문 금액 89000원"}
  → GET /api/orders/2: status "PAYMENT_FAILED", history에 실패 이력 추가

POST /api/payments/confirm
  Body: {"orderId":2,"paymentKey":"smoke_ok_key_2","amount":89000}
  → HTTP 200 {order.status:"PAID", payment:{status:"APPROVED", provider:"MOCK", amount:89000}, idempotentReplay:false}

같은 paymentKey로 재전송
  → HTTP 200 idempotentReplay:true (Payment 1건, 재고 차감 1회, PAID 이력 1개)
```

**주문/결제 오류 코드**

| HTTP | 코드 | 상황 |
|---:|---|---|
| 400 | `PAYMENT_AMOUNT_MISMATCH` | confirm amount ≠ 주문 total_amount (서버 금액 검증 실패) |
| 400 | `CART_EMPTY` / `INVALID_QUANTITY` / `OUT_OF_STOCK` | 빈 장바구니 주문, 잘못된 수량, 장바구니 담기/주문 생성 시 재고 부족 |
| 402 | `PAYMENT_DECLINED` | 목 PG 승인 거절(`fail_` 키) |
| 401 | `LOGIN_REQUIRED` | 비로그인 주문/결제/장바구니 |
| 403 | `ORDER_FORBIDDEN` / `CART_ITEM_FORBIDDEN` | 타인 주문 조회·결제·취소, 타인 장바구니 수정 |
| 404 | `ORDER_NOT_FOUND` / `PRODUCT_NOT_FOUND` | 없는 주문/상품 |
| 409 | `PAYMENT_KEY_ALREADY_USED` | 다른 주문에 쓴 paymentKey, 또는 실패한 paymentKey 재사용 |
| 409 | `ORDER_ALREADY_PAID` / `ORDER_CANCELLED` | 이미 결제 완료/취소된 주문에 결제 시도, PAID 주문 취소 |
| 409 | `OUT_OF_STOCK` | 주문 후 결제 시점 재고 재확인에서 부족 |

### 2-4-5. 화면 흐름 (MovieBox JSP → Thymeleaf)

| MovieBox | atlas-shop URL | 템플릿 | 테스트 |
|---|---|---|---|
| `StoreList.jsp`/`Main.jsp` | `GET /products`, `GET /products/{id}` | `products.html`, `product/detail.html` | `ShopPageFlowTest` |
| `CartAdd.do` → `Cart.do` | `POST /cart/add` → `GET /cart` | `cart.html` | `ShopPageFlowTest.fullScreenFlow` |
| `Payment.do` | `GET /checkout` | `checkout.html` (hidden `idempotencyKey`, `paymentKey`, `amount`) | `ShopPageFlowTest` |
| `Order.do` → `OrderComplete.jsp` | `POST /checkout` → redirect `GET /orders/{id}/complete` | `order/complete.html` | `ShopPageFlowTest` |
| 주문 목록 | `GET /orders` | `orders.html` | `ShopPageFlowTest` |

`ShopPageFlowTest.tamperedCheckoutPageShowsAmountMismatch`: 결제 화면에서 `amount` hidden 값을 1000으로 바꿔 제출 → HTTP 400 오류 화면(`PAYMENT_AMOUNT_MISMATCH`), 주문은 `PAYMENT_FAILED`로 남고 재고는 그대로임을 검증합니다.

## 2-5. 테스트와 실제 실행 로그 (실패도 그대로 기록)

### 2-5-1. 테스트 목록 (최종 24개)

| 테스트 클래스 | 수 | 대표 검증 내용 |
|---|---:|---|
| `ReviewFlowTest` | 9 | 리뷰 CRUD, buyerVerified(PAID만), PENDING_PAYMENT 주문은 작성 불가, 1인 1리뷰 409, 작성자/관리자 권한, report/hidden 스팸 제외 및 restore, 베스트 분리, 페이징·키워드·정렬, 검증 오류, 1000자 초과 |
| `OrderPaymentFlowTest` | 8 | Cart→Order→Payment 해피 패스(총액 27,500원 서버 계산·클라이언트 1원 조작 무시·가격 스냅샷·재고 차감·장바구니 비움·이력 2단계), 금액 변조 400 및 실패 이력 후 재시도 성공, 가격 변경 후 스냅샷 기준 검증, Idempotency-Key 중복 주문 방지(회원별 키), paymentKey 멱등성(재고 1회 차감), paymentKey 교차 재사용 409, PG 거절 402→재시도, 재고 부족/빈 장바구니/취소/권한 오류 |
| `ShopPageFlowTest` | 2 | Thymeleaf 로그인→상품→장바구니→결제→주문 완료→주문 내역, 화면 금액 변조 400 |
| `ReviewPageTemplateTest` | 2 | 공지사항 템플릿 화면 흐름(목록→작성→상세→수정→신고→삭제), 작성 폼 접근 제어(비로그인 redirect, 비구매자 403, 없는 상품 404) |
| `AuthProductApiTest` | 2 | 회원가입(BCrypt `$2…` 해시 확인)/로그인/내 정보/로그아웃, 상품 CRUD 관리자 권한 |
| `AtlasShopApplicationTests` | 1 | 컨텍스트 로딩 |
| **합계** | **24** | **0 failed** |

### 2-5-2. 실제 실패 로그 ① — 컴파일 실패 (수정 완료)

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

- 원인: `OrderService.toResponse(Order)`이 package-private인데 `com.atlas.shop.payment`의 `PaymentService`에서 호출
- 수정: `public OrderDtos.OrderResponse toResponse(Order order)`로 변경 → 재실행 `BUILD SUCCESSFUL in 10s`

### 2-5-3. 실제 실패 로그 ② — 테스트 1건 실패 (원인 분석 후 수정)

1차 `gradle test`:

```
OrderPaymentFlowTest > 재고 부족/빈 장바구니/취소/권한 오류 처리 FAILED
    com.atlas.shop.common.ApiException at OrderPaymentFlowTest.java:399

24 tests completed, 1 failed
BUILD FAILED in 26s
```

상세:

```
com.atlas.shop.common.ApiException: 재고가 부족합니다. '재고 상품' 남은 수량: 1
	at com.atlas.shop.order.OrderService.createOrder(OrderService.java:75)
	at com.atlas.shop.IntegrationTestSupport.buyProduct(IntegrationTestSupport.java:102)
	at com.atlas.shop.OrderPaymentFlowTest.stockCartCancelAndAuthErrors(OrderPaymentFlowTest.java:399)
```

- 원인: 앞선 실패 주문의 **장바구니(수량 2)가 남아 있는 상태**에서 테스트가 상품 재고를 1로 줄이고, 같은 회원으로 다음 구매를 시도 → 재고(1) < 수량(2)으로 `OUT_OF_STOCK`이 정상 발생. **애플리케이션 버그가 아니라 테스트 시나리오 간 장바구니 정리 누락**이었습니다. (오히려 장바구니 재고 검증이 동작함을 확인)
- 수정: 다음 구매 전에 `cartService.clear(buyer.getId())` 추가
- 재실행: 전체 통과

### 2-5-4. 최종 테스트 실행 로그 (실제)

명령: `./gradlew --no-daemon clean test` (JDK 21.0.13.1, Gradle 8.14.3, `docs/test-run.log`)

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

테스트 결과 XML 집계: `ReviewFlowTest 9/9`, `OrderPaymentFlowTest 8/8`, `ShopPageFlowTest 2/2`, `ReviewPageTemplateTest 2/2`, `AuthProductApiTest 2/2`, `AtlasShopApplicationTests 1/1` → **TOTAL 24, FAIL 0**.

(참고: 중간에 `./gradlew --no-daemon test`가 캐시 때문에 `:test UP-TO-DATE`로 끝난 적이 있어, 실제 테스트가 실행되는 로그를 남기기 위해 `clean test`로 다시 돌렸습니다.)

### 2-5-5. 실제 서버 기동 + HTTP 스모크 테스트 (실제 로그)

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

`docs/smoke-test.log` 요약 (실제 curl 요청/응답):

| # | 요청 | 결과 |
|---:|---|---|
| 1 | `GET /products` | HTTP 200, 상품 목록 HTML에 '무선 이어폰' 포함 |
| 2 | `POST /api/auth/login` (buyer@atlas.shop) | HTTP 200 `{"id":2,"email":"buyer@atlas.shop","name":"김구매","role":"MEMBER"}` |
| 3 | `GET /api/products` | HTTP 200 상품 4개 (무선 이어폰 59,000원 재고 19 — 시드 결제로 20→19, 기계식 키보드 89,000원 재고 15 …) |
| 4 | `POST /api/cart/items` (productId=2, quantity=1) | HTTP 200 `totalAmount: 89000` |
| 5 | `POST /api/orders` (Idempotency-Key: smoke-1, body `{"amount":1,"totalAmount":1}`) | HTTP 201, `orderId: 2`, `orderNo: ORD-20261216204251-529215C0`, **`totalAmount: 89000`** (클라이언트 1원 무시) |
| 6 | `POST /api/payments/confirm` (amount 1) | **HTTP 400** `PAYMENT_AMOUNT_MISMATCH` "결제 금액 검증 실패: 요청 1원 / 주문 금액 89000원" |
| 7 | `GET /api/orders/2` | `status: "PAYMENT_FAILED"`, history에 실패 이력 |
| 8 | `POST /api/payments/confirm` (amount 89000, 새 paymentKey) | HTTP 200, `order.status: "PAID"`, `payment.status: "APPROVED"` |
| 9 | 같은 paymentKey 재전송 | HTTP 200, `idempotentReplay: true` |
| 10 | `POST /api/products/2/reviews` (rating 5) | HTTP 201, `buyerVerified: true`, `reviewId: 1` |
| 11 | `GET /api/products/2/reviews` | HTTP 200, `averageRating: 5.0`, `reviewList` 1건 |
| 12 | `GET /products/2/reviews` (Thymeleaf 화면) | HTTP 200, 리뷰 내용 렌더링 확인 |
| 13 | 비구매 회원(admin)이 `POST /api/products/2/reviews` | **HTTP 403** `REVIEW_BUYER_ONLY` |

## 2-6. 산출물 목록 (파일 경로)

| 경로 | 내용 |
|---|---|
| `atlas-shop/build.gradle`, `settings.gradle`, `gradlew`, `gradlew.bat`, `gradle/wrapper/` | Spring Boot 4.1.0 / Java 21 toolchain / Gradle wrapper 8.14.3 |
| `atlas-shop/src/main/java/com/atlas/shop/review/` | `ProductReview`, `ProductReviewRepository`, `ReviewService`, `ReviewDtos` — 공지 템플릿을 옮긴 리뷰 모듈 |
| `atlas-shop/src/main/java/com/atlas/shop/web/ReviewPageController.java` | MovieBox NoticeController 7개 액션 대응 Thymeleaf 컨트롤러 |
| `atlas-shop/src/main/java/com/atlas/shop/api/ReviewApiController.java` | 리뷰 REST API + 관리자(베스트/숨김/복구) |
| `atlas-shop/src/main/java/com/atlas/shop/order/` | `Order`, `OrderItem`, `OrderStatus`, `OrderStatusHistory`, Repository 3개, `OrderService`, `OrderDtos` |
| `atlas-shop/src/main/java/com/atlas/shop/payment/` | `Payment`, `PaymentRepository`, `PaymentGateway`, `MockPaymentGateway`, `PaymentService`, `PaymentDtos` |
| `atlas-shop/src/main/java/com/atlas/shop/cart/` | `CartItem`, `CartItemRepository`, `CartService`, `CartDtos` |
| `atlas-shop/src/main/java/com/atlas/shop/member/`, `product/`, `common/`, `config/` | 회원/상품/인증, 예외 처리, 세션 리졸버, `DataSeeder` |
| `atlas-shop/src/main/java/com/atlas/shop/api/`, `web/` | REST 컨트롤러 6개(Auth/Product/Review/Cart/Order/Payment), 화면 컨트롤러 6개 |
| `atlas-shop/src/main/resources/templates/` | `products.html`, `product/detail.html`, `review/{list,detail,form}.html`, `cart.html`, `checkout.html`, `order/complete.html`, `orders.html`, `login.html`, `signup.html`, `error.html`, `fragments/header.html` |
| `atlas-shop/src/main/resources/application*.properties` | H2 기본 / MySQL 프로필 / 테스트 프로필 |
| `atlas-shop/docs/mysql-schema.sql`, `docker-compose.yml` | MySQL 8 DDL 8개 테이블 + 컨테이너 정의 |
| `atlas-shop/src/test/java/com/atlas/shop/` | 통합 테스트 6개 클래스 + `IntegrationTestSupport` (24 tests) |
| `atlas-shop/docs/test-run.log`, `app-run.log`, `smoke-test.log`, `development-log.md` | 실제 실행 로그 및 개발 과정 기록 |
| `atlas-shop/README.md` | 실행 방법, 계정, 설계 매핑, API, 테스트 결과, 한계 |

## 2-7. 검증 현황과 한계 (검증된 것 vs 아직 아닌 것)

**실제로 검증한 것**
- Java 21 + Gradle 8.14.3 + Spring Boot 4.1.0으로 컴파일·`bootJar`·`java -jar` 기동 성공
- `./gradlew clean test` **24 테스트 전부 통과** (H2 MySQL 호환 모드)
- 실제 기동한 서버(JAR) 대상 HTTP 스모크 테스트: 로그인, 상품, 장바구니, 주문, 금액 변조 결제 400, 정상 결제 200, 멱등 재결제, 리뷰 작성/목록/화면, 비구매자 403
- MockMvc로 Thymeleaf 화면 렌더링·리다이렉트 흐름 검증(리뷰 목록/상세/작성/수정/삭제/신고, 장바구니/결제/주문 완료/주문 내역)

**아직 검증하지 못했거나 구현하지 않은 것 (문서/보고에서 과장하지 않음)**
- **MySQL 8 컨테이너 실제 기동은 이 환경에 Docker가 없어 하지 못했습니다.** `docs/mysql-schema.sql`과 `docker-compose.yml`은 작성했고 JPA 엔티티·H2(MySQL 모드)에서 스키마가 동작하지만, 사용자 PC에서 `docker compose up -d` 후 `SPRING_PROFILES_ACTIVE=mysql ./gradlew bootRun` 확인이 필요합니다.
- **실제 PG(토스페이먼츠) 연동은 하지 않았습니다.** 현재는 Mock PG이며, 테스트 키 연동은 `PaymentGateway` 구현체 교체로 가능하도록 분리만 해 두었습니다. 실결제는 사업자등록·PG 계약 후 범위입니다.
- 리뷰 사진은 `photo_filename`/`photo_realname` **메타데이터만 저장**하며 실제 멀티파트 파일 업로드/다운로드(`NoticeFileServlet` 대응)는 아직 없습니다.
- 결제 완료 주문의 환불/부분취소, 배송지·배송 상태, 쿠폰은 범위 밖입니다.
- 로그인은 세션 기반 데모 인증입니다. 운영 전환 시 Spring Security 필터 체인, CSRF, 세션 고정 방지, 시도 횟수 제한을 추가해야 합니다.
- 브라우저 자동화 스크린샷은 만들지 않았고, 화면은 MockMvc 렌더링 테스트 + curl 응답으로 검증했습니다.

## 2-8. 이 작업에서 얻은 것 — 이력서·면접 포인트

**이력서 한 줄 예시**
"MovieBox에서 담당한 공지사항 CRUD 템플릿(7개 액션·페이징·검색·고정글·조회수)을 Spring Boot 상품 리뷰 모듈로 전환하고, 결제완료 구매자만 1인 1리뷰 작성·신고/숨김 스팸 제외 필터를 구현. 매점 주문·결제 흐름을 장바구니→주문→결제로 옮기며 서버 금액 검증·가격 스냅샷·Idempotency-Key·paymentKey 멱등성·상태 이력 테이블을 도입해 클라이언트 금액 변조를 차단(통합 테스트 24/24 통과)."

**예상 면접 질문 & 답변 요지**

1. **"템플릿 구조가 뭔가요?"**
   → 반복되는 뼈대에 데이터만 갈아 끼우는 구조. 화면 템플릿(Thymeleaf: HTML+`th:*`에 Model 데이터 치환)과 CRUD 모듈 패턴 템플릿(Controller–Service–Repository–DTO–View) 두 가지로 나눠 설명. MovieBox 공지사항의 7개 액션을 atlas-shop 리뷰로 1:1 매핑한 표를 제시.
2. **"공지사항 코드를 리뷰로 옮길 때 무엇을 바꿨나?"**
   → URL·역할 분담·페이징(10건)·keyword 검색·고정글(bestList) 구조는 유지. 도메인 규칙을 바꿈: `notice.writer` 문자열 → `member_id` FK + 조인, 작성 권한을 "관리자"에서 "결제완료 구매자 1인 1리뷰"로, `is_pinned` → `is_best`, 스팸 제외(`reported`/`hidden`)와 평균 별점 추가.
3. **"클라이언트가 금액을 변조하면 어떻게 막나?"**
   → 주문 생성 시 클라이언트 본문의 금액을 무시하고 DB 상품 가격으로 `total_amount`와 `order_items.unit_price` 스냅샷을 서버가 계산·저장. 결제 confirm에서 요청 `amount`를 `order.total_amount`와 대조해 불일치 시 400 `PAYMENT_AMOUNT_MISMATCH`·`PAYMENT_FAILED` 이력만 남기고 승인하지 않음. 주문 후 상품 가격이 바뀌어도 스냅샷 기준으로 검증하는 테스트로 증명.
4. **"중복 결제·중복 주문은 어떻게 막나?"**
   → 주문은 회원별 `Idempotency-Key` UNIQUE(같은 키 재요청 시 기존 주문 200 반환), 결제는 `paymentKey` UNIQUE(같은 키 재confirm 시 `idempotentReplay=true`로 기존 승인 반환, 재고/이력 추가 없음). 다른 주문에 같은 `paymentKey`를 쓰면 409.
5. **"왜 실패 이력까지 남기나?"**
   → 금액 불일치·PG 거절·재고 부족으로 결제가 실패하면 주문은 `PAYMENT_FAILED`로 남고 `order_status_history`에 `from → PAYMENT_FAILED`와 사유(요청 금액/주문 금액 차이, PG 거절 메시지 등)가 기록되어 추적·재시도·디버깅이 가능. 성공하면 같은 주문이 `PAYMENT_FAILED → PAID`로 이어진다.
6. **"신고된 리뷰는 어떻게 처리하나?"**
   → `report` 호출 시 `reported=true`가 되고 목록·베스트·평균 별점·공개 수·상세 조회(404) 어디에도 포함되지 않음. 관리자는 `restore`로 `hidden=false, reported=false` 복구 가능. 테스트로 평균 별점 변화(3.0 → 1.0 → 다시 3.0)까지 검증.

---

*이 문서는 atlas-shop 실제 구현 결과를 바탕으로 작성되었습니다. 검증하지 못한 항목은 2-7에 별도로 표시했습니다.*
