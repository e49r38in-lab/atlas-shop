# 배포 절차서 (DEPLOYMENT)

> 목표: 저장소 → 클라우드에 **실제로 살아 있는 URL** 을 만든다.
> 코드·설정·문서는 모두 준비되어 있고, **계정 관련 클릭만 사용자가** 한다.
> 최종 갱신: 2026-12-17

---

## 0. 어떤 플랫폼을 쓰나 (먼저 결정)

| | **Railway (1순위 권장)** | Render (대안) |
|---|---|---|
| 앱 | 무료 플랜(0.5GB/1vCPU) | 무료 플랜(512MB/0.1 CPU) |
| **MySQL** | **무료 플랜에 단일 노드 MySQL 포함** | **없음** (무료 DB는 Postgres, 30일 만료) |
| 무료로 앱+DB 가능? | **가능** | 불가능 — 외부 MySQL 계약 필요 |
| 슬립 | 5~10분 무트래픽 시 슬립 | 15분 무트래픽 시 슬립(재기동 ~1분) |
| 카드 | 불필요($5/월 상당 크레딧) | 불필요 |

→ **MySQL 8 을 그대로 쓰려면 Railway 무료 플랜이 유일하게 $0 로 앱+DB 를 함께 올릴 수 있다.**
→ Render 는 "앱만 Render, DB는 외부 MySQL" 일 때만 쓴다(외부 무료 MySQL은 2026-12 기준 Aiven 무료 MySQL이 폐지되어 선택지가 매우 좁다).

---

## 1. Railway 로 배포 (권장, 약 10분)

### 사용자가 하는 일 (정확히 3개)
1. **GitHub 계정으로 Railway 가입/로그인** — https://railway.com (카드 등록 없음)
2. **New Project → Deploy from GitHub repo → `atlas-shop` 선택** (권한 요청 시 해당 저장소 허용)
3. **MySQL 추가 + 변수 5개 연결** (아래 3단계, 화면에서 참조 선택)

계정 생성·로그인·결제는 사용자 몫입니다. 아래는 화면 순서입니다.

### 1-1. 프로젝트 만들기
- https://railway.com → **Login with GitHub**
- 대시보드 → **New Project** → **Deploy from GitHub repo** → `e49r38in-lab/atlas-shop`
- Railway가 저장소의 `Dockerfile` 을 자동으로 감지한다(별도 빌드 설정 불필요).
- 첫 배포는 DB가 없어 **실패하는 것이 정상**이다(`DB_URL` 없음 → `Application failed to start`). 다음 단계에서 DB를 붙이고 재배포한다.

### 1-2. MySQL 추가
- 프로젝트 화면 → **+ New** → **Database** → **Add MySQL**
- 생성되면 서비스 이름이 `MySQL` 로 생긴다. (무료 플랜: 단일 노드, 0.5GB 볼륨)

### 1-3. 앱에 환경변수 연결
`atlas-shop` 서비스 → **Variables** → **+ New Variable** → 각 키를 추가.
값은 직접 치지 말고 **Add Reference → MySQL → 해당 변수** 를 고른다(오타·유출 방지).

| 키 | 값(Reference) |
|---|---|
| `SPRING_PROFILES_ACTIVE` | (직접 입력) `prod` |
| `DB_HOST` | `${{MySQL.MYSQLHOST}}` |
| `DB_PORT` | `${{MySQL.MYSQLPORT}}` |
| `DB_NAME` | `${{MySQL.MYSQLDATABASE}}` |
| `DB_USERNAME` | `${{MySQL.MYSQLUSER}}` |
| `DB_PASSWORD` | `${{MySQL.MYSQLPASSWORD}}` |
| `DB_POOL_SIZE` | (직접 입력) `3` |
| `SESSION_COOKIE_SECURE` | (직접 입력) `true` |
| `JAVA_OPTS` | (직접 입력) `-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Seoul` |

> 왜 `DB_URL` 대신 조각으로 넣나: Railway의 `MYSQL_URL` 은 `mysql://…` 형식이라 JDBC(`jdbc:mysql://…`)가 아니다. 이 앱은 `DB_HOST/DB_PORT/DB_NAME` 조각으로 URL을 조립한다(`application-prod.yml`).

### 1-4. 포트·도메인
- Railway는 `PORT` 를 자동 주입하고, 앱은 `server.port=${PORT:8080}` 로 받는다(설정 완료).
- 서비스 → **Settings → Networking → Generate Domain** → `https://atlas-shop-production-xxxx.up.railway.app` 발급.
- 헬스체크: **Settings → Deploy → Healthcheck Path** 에 `/actuator/health/readiness` 입력(권장).

### 1-5. 재배포 & 확인
- **Deploy** (또는 저장소에 push 하면 자동 배포)
- 로그에 아래 순서가 보이면 성공:
  1. `Flyway` → `Successfully applied 1 migration` (첫 배포만)
  2. `Tomcat started on port ...`
  3. `Started AtlasShopApplication in N seconds`
- 확인: `https://<도메인>/actuator/health/readiness` → `{"status":"UP"}`

---

## 2. Render 로 배포 (대안 — 외부 MySQL 필요)

1. https://render.com 가입(GitHub 로그인)
2. **New → Blueprint** → `atlas-shop` 저장소 선택 → `render.yaml` 자동 인식
3. 대시보드가 요구하는 `sync:false` 값 입력: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (**외부 MySQL** 접속 정보)
4. **Apply** → 배포 → `/actuator/health/readiness` 확인

- 외부 MySQL 은 TLS 를 켠다: `jdbc:mysql://<host>:<port>/<db>?useSSL=true&requireSSL=true&serverTimezone=Asia/Seoul&characterEncoding=utf8`
- 무료 인스턴스는 15분 뒤 슬립하고 **재기동에 약 1분** 걸린다(공식 문서). 파일시스템은 휘발성이라 업로드 파일 보관 불가.
- 무료 플랜에서는 SSH/셸이 없어 컨테이너 안에 들어갈 수 없다 → 문제 분석은 로그와 헬스체크로만 한다.

---

## 3. 배포 직후 확인 (5분 체크리스트)

```bash
BASE=https://<도메인>
curl -s $BASE/actuator/health/readiness         # {"status":"UP"}
curl -s $BASE/actuator/health/liveness          # {"status":"UP"}
curl -s $BASE/actuator/info                     # 빌드 시각·버전
curl -s -o /dev/null -w "%{http_code}\n" $BASE/products          # 200
curl -s -o /dev/null -w "%{http_code}\n" $BASE/api/products      # 200
curl -s $BASE/api/unknown                        # 404 JSON(code·requestId)
curl -sD - -o /dev/null $BASE/products | grep -i x-request-id    # 헤더 존재
```
브라우저: `/products` → 상품 4개(한글) → 로그인(`buyer@atlas.shop` / `password123`) → 장바구니 → 결제(목 PG) → 주문 완료.
로그에서 방금 요청의 `requestId` 가 검색되는지 확인.

**첫 배포에서 자주 나는 실패**
| 로그 | 원인 | 조치 |
|---|---|---|
| `DB_URL`/`Communications link failure` | DB 미연결 | §1-2, §1-3 변수 확인 후 재배포 |
| `Schema validation: missing table` | Flyway 미실행/다른 DB | `flyway_schema_history` 확인, `DB_NAME` 확인 (RUNBOOK §3-3) |
| `Port already in use`/`Application failed to respond` | 고정 포트 사용 | `PORT` 환경변수를 덮어쓰지 않았는지 확인 |
| 컨테이너 OOM 재시작 | 512MB 초과 | `JAVA_OPTS=-XX:MaxRAMPercentage=55~65`, `DB_POOL_SIZE=2` |

---

## 4. 무료 티어 사실 확인 (2026-12-17, 공식 문서)

- **Railway Free**: $5 상당 사용량/월, 카드 불필요, 프로젝트 1개·서비스 3개, 서비스당 0.5GB RAM/1vCPU, 볼륨 0.5GB, **5~10분 무트래픽 시 슬립(다음 요청에 기동)**, MySQL/Postgres 단일 노드 제공, 로그 7일. (railway.com/pricing, docs.railway.com/pricing/free-plan)
- **Render Free**: 웹 서비스 750 인스턴스시간/월, 512MB/0.1CPU, **15분 무트래픽 슬립·재기동 약 1분**, 휘발성 파일시스템, SSH/셸 없음, 롤백은 최근 2개 배포, **무료 DB는 Postgres만(1GB·생성 30일 후 만료)**. (render.com/docs/free)
- **참고 실측**: 과거 이 프로젝트에서 Render 무료 URL을 두드렸을 때 첫 응답이 130~240초 무응답(HTTP 000)이었다(2026-12-16 기록). 슬립 상태 콜드 스타트가 원인으로 보이며, 시연 전 워크업이 필요하다.

---

## 5. 배포 후 남는 일

- [ ] UptimeRobot 무료 모니터 2개 등록 → `docs/MONITORING.md`
- [ ] 첫 백업 1회 실시 → `docs/RUNBOOK.md` §5
- [ ] 배포 기록 1줄 남기기(커밋 SHA, 도메인, 배포 시각)
- [ ] 면접용으로 "배포 URL + CI 실행 링크 + 롤백 리허설 기록" 3종 세트 확보
