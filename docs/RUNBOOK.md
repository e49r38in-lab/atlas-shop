# atlas-shop RUNBOOK (운영·장애 대응 매뉴얼)

> 대상: 이 서비스를 배포·운영하는 사람(본인).
> 목적: **"지금 무슨 일이 났고, 무엇을 먼저 할지"** 를 30초 안에 알 수 있게 한다.
> 최종 갱신: 2026-12-17 · 검증 환경: 로컬 MySQL 8.4.0 + prod 프로필 실기동, GitHub Actions(배포 후 갱신)

---

## 0. 30초 요약 — 지금 장애인가?

| 확인 | 방법 | 정상 |
|---|---|---|
| 서비스 살아 있나 | 브라우저로 `https://<도메인>/actuator/health/readiness` | `{"status":"UP"}` |
| 화면이 뜨나 | `https://<도메인>/products` | 상품 4개 목록 |
| 최근 배포가 문제인가 | 플랫폼 대시보드 → Deploys → 마지막 배포 시각과 증상 시작 시각 비교 | 증상이 배포 직후 시작되면 **롤백(§4)** |
| 무료 티어 슬립인가 | 첫 요청만 느리고 두 번째부터 빠름 | 정상 동작(§3-1). 장애 아님 |

증상이 배포 직후 시작됐다 → **§4 롤백**. 그 외 → **§3 증상별 대응**.

---

## 1. 서비스 구성 (무엇이 어디에 있나)

| 구성요소 | 내용 | 위치 |
|---|---|---|
| 애플리케이션 | Spring Boot 4.1 / Java 21, 포트는 `PORT` 환경변수 | Railway(1순위) 또는 Render |
| DB | MySQL 8.4 (Flyway가 스키마 관리) | Railway MySQL 템플릿 / 외부 MySQL |
| 이미지 | 멀티스테이지 Dockerfile, non-root(uid 10001) | `Dockerfile` |
| CI | 테스트 34개(실 MySQL) + prod 부팅 스모크 + 이미지 빌드 | `.github/workflows/ci.yml` |
| 스키마 | `src/main/resources/db/migration/V1__init.sql` (Flyway) | 저장소 |
| 헬스체크 | liveness `/actuator/health/liveness`, readiness `/actuator/health/readiness` | 앱 |
| 모니터링 | UptimeRobot 무료(5분 간격) | `docs/MONITORING.md` |
| 배포 절차 | Railway/Render 단계별 | `docs/DEPLOYMENT.md` |

**설정 원칙**: 운영 설정은 **환경변수만** 쓴다(`application-prod.yml`). 비밀번호·DB URL은 저장소에 없다(CI 로그에도 남기지 않는다).

| 환경변수 | 필수 | 예시 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | ✅ | `prod` |
| `DB_URL` 또는 `DB_HOST`/`DB_PORT`/`DB_NAME` | ✅ | `jdbc:mysql://mysql.railway.internal:3306/railway?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Seoul` |
| `DB_USERNAME` / `DB_PASSWORD` | ✅ | Railway 변수 참조값 |
| `DB_POOL_SIZE` | – | 무료 티어 `3` |
| `SESSION_COOKIE_SECURE` | – | https 배포 `true`(로컬 http 검증은 `false`) |
| `ATLAS_SEED_ENABLED` | – | 데모 시드. 운영에서 비우려면 `false` |
| `JAVA_OPTS` | – | `-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError` |
| `PORT` | – | 플랫폼이 자동 주입 |

---

## 2. 현재 배포된 버전 확인

```bash
curl -s https://<도메인>/actuator/info
# {"app":{"name":"atlas-shop",...},"build":{"version":"0.0.1-SNAPSHOT","time":"2026-12-17T..."}}
```
- `build.time` = 이미지 빌드 시각. 대시보드의 마지막 배포 시각과 다르면 **이미지가 실제로 갱신되지 않은 것**이다(캐시·배포 실패 의심).
- 코드 버전은 `git log -1 --oneline` 과 대시보드의 커밋 SHA를 비교한다.

---

## 3. 증상별 대응

### 3-1. 첫 접속이 30초~1분 느리다 (무료 티어 슬립)
- **원인**: 무료 플랜은 무트래픽 시 슬립한다(Railway 5~10분, Render 15분). 첫 요청에 콜드 스타트.
- **정상 동작이다.** 두 번째 요청부터 정상 속도(로컬 실측 부팅 6~12초, Render 공식 안내 약 1분).
- **줄이려면**: 유료 플랜(항상 켜짐) 또는 주기적 워크업. 단, 워크업은 크레딧을 소모한다(§7).
- **면접/시연 전 1분 전에** `/products` 를 한 번 열어 깨워 두면 된다.

### 3-2. 502 / 503 / "Application failed to respond"
1. 대시보드 → Deploys → 마지막 배포 상태가 `Failed`/`Crashed` 인지 확인.
2. 로그에서 `APPLICATION FAILED TO START` 검색 → 아래 3-3, 3-4 로 분기.
3. 3분 내 원인을 못 찾으면 **§4 롤백** 후 로그를 천천히 본다(서비스 복구가 우선).

### 3-3. `Schema validation: missing table [...]` / Flyway 실패
- **의미**: 엔티티와 실제 DB 스키마가 불일치. 이 앱은 `ddl-auto=validate` 라 **일부러 뜨지 않는다**(잘못된 스키마로 조용히 도는 것보다 안전).
- 확인: DB에 `flyway_schema_history` 가 있는지, 마지막 `success=1` 인지.
  ```sql
  SELECT installed_rank, version, description, success, installed_on FROM flyway_schema_history ORDER BY installed_rank;
  SHOW TABLES;
  ```
- 조치:
  - 테이블이 아예 없음 → DB가 비었거나 다른 DB를 보고 있다. `DB_URL` 의 DB 이름 확인 → 재배포(Flyway가 V1 적용).
  - `flyway_schema_history` 는 있는데 테이블이 일부 없음 → **수동 조작 흔적**. 백업 후 `V1__init.sql` 을 수동 적용하고 재배포.
  - 마이그레이션 파일을 고쳐서 checksum 이 깨진 경우(`Validate failed: checksum mismatch`) → 적용된 파일은 **고치지 않는다**. 새 `V2__*.sql` 을 추가한다.
- 임시 응급조치(권장하지 않음, 기록 남길 것): `DB_DDL_AUTO=update` 로 한 번 띄워 스키마를 맞춘 뒤 즉시 `validate` 로 되돌린다.

### 3-4. DB 연결 실패 (`Communications link failure`, `Access denied`, `Too many connections`)
| 메시지 | 원인 | 조치 |
|---|---|---|
| `Access denied for user` | 계정/비밀번호 불일치, 호스트 제한 | 대시보드 환경변수 재확인, DB 사용자 권한 확인 |
| `Communications link failure` | DB 슬립/재시작, 네트워크 | DB 서비스 상태 확인 → 앱 재시작. 재발 시 `DB_HOST` 를 내부 주소로 |
| `Public Key Retrieval is not allowed` | MySQL8 인증 방식 | `DB_URL` 에 `allowPublicKeyRetrieval=true` |
| `Too many connections` | 풀 크기 과다/커넥션 누수 | `DB_POOL_SIZE=2~3`, 앱 재시작 |
| `Unknown database` | DB 이름 오타 | `DB_URL`/`DB_NAME` 확인 |

### 3-5. 500 이 특정 요청에서만 난다
1. 화면에 표시된 **요청 ID** 를 확인한다(오류 페이지 하단 "문의하실 때 이 요청 ID…", API는 응답 JSON `requestId`).
2. 플랫폼 로그에서 그 ID로 검색:
   ```
   requestId:"a1b2c3d4e5f6"
   ```
3. 5xx 는 서버 로그에 스택트레이스가 남는다(`unhandled api exception` / `unhandled page exception`). 4xx 는 `warn` 한 줄만 남는다(정상).
4. 재현 절차를 적고, 필요하면 §6 으로 되돌린다.

### 3-6. 로그인이 안 된다 / 로그인 후 계속 튕긴다
- https 배포에서 `SESSION_COOKIE_SECURE=true` 여야 한다. http 로 테스트하면 쿠키가 저장되지 않아 로그인이 유지되지 않는다(로컬 검증 시 `false`).
- 프록시 뒤 https 인식: `server.forward-headers-strategy=framework`(설정됨). 이게 빠지면 쿠키가 http 로 판단돼 거부된다.
- 세션은 메모리 저장(단일 인스턴스 전제). 인스턴스를 2개 이상으로 늘리면 로그인이 랜덤하게 풀린다 → 늘리려면 세션 저장소(Redis) 필요.

### 3-7. 메모리 부족 (`OutOfMemoryError`, 컨테이너 재시작 반복)
- 무료 인스턴스는 512MB. `JAVA_OPTS=-XX:MaxRAMPercentage=60~70` 로 낮춘다.
- `ExitOnOutOfMemoryError` 가 켜져 있어 OOM 시 프로세스가 즉시 죽고 플랫폼이 재시작한다(좀비 상태 방지).
- 급하면 `DB_POOL_SIZE` 와 `thymeleaf.cache` 를 확인(캐시는 운영에서 true).

---

## 4. 롤백 (배포가 원인일 때, 5분 안에)

**원칙: 코드를 고치기 전에 먼저 되돌린다.**

1. 대시보드 → 해당 서비스 → **Deploys** → 직전 정상 배포 선택 → **Rollback / Redeploy**.
   - Render: 무료 플랜도 **최근 2개 배포로 롤백** 가능(공식 문서).
   - Railway: Deployments 목록에서 이전 배포를 Redeploy.
2. `/actuator/health/readiness` 가 `UP` 인지, `/products` 200 인지 확인.
3. 원인 커밋을 `git revert` 로 되돌려 main 에 반영 → CI 통과 → 자동 재배포.
   ```bash
   git revert <문제커밋>
   git push origin main
   ```
4. **DB 마이그레이션은 롤백되지 않는다.** 스키마를 바꾼 배포를 되돌릴 때는 앱 버전과 스키마 호환성을 먼저 확인한다(그래서 마이그레이션은 "추가만" 한다: 컬럼 삭제·이름 변경 금지, 새 컬럼은 nullable/default).
5. 롤백 사실과 시각, 원인 커밋, 영향 범위를 §9 템플릿에 기록한다.

---

## 5. DB 백업 / 복구

> 무료 티어에는 자동 백업이 없다. **백업은 내가 만든다.**

### 5-1. 백업 (배포 전·주 1회·스키마 변경 전)
로컬에 MySQL 클라이언트가 있으면(또는 컨테이너에서):
```bash
# 스키마 + 데이터 전체
mysqldump -h <host> -P <port> -u <user> -p \
  --single-transaction --no-tablespaces --set-gtid-purged=OFF \
  --default-character-set=utf8mb4 <dbname> > backup-$(date +%Y%m%d-%H%M).sql

# 스키마만
mysqldump -h <host> -u <user> -p --no-data <dbname> > schema-$(date +%Y%m%d).sql
```
- `--single-transaction`: 서비스 중에도 일관된 스냅샷(InnoDB).
- 백업 파일은 **저장소에 커밋하지 않는다**(개인정보 포함 가능). Google Drive 등 개인 저장소에 둔다.
- 복구 연습은 최소 1회 해본다(백업이 있어도 복구 못 하면 백업이 아니다).

### 5-2. 복구
```bash
# 1) 새 DB 생성(플랫폼 콘솔 또는 SQL)
CREATE DATABASE atlas_shop CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

# 2) 복구
mysql -h <host> -u <user> -p <dbname> < backup-YYYYMMDD-HHMM.sql

# 3) 확인
SELECT COUNT(*) FROM product; SELECT COUNT(*) FROM orders;
SELECT installed_rank, version, success FROM flyway_schema_history ORDER BY installed_rank;
```
- 복구 후 앱 재배포 → `readiness=UP` 확인.
- **Flyway 이력까지 함께 복구**해야 한다. 데이터만 넣고 이력을 빼면 다음 배포에서 마이그레이션이 다시 돌아 실패한다.

### 5-3. 백업 주기(권장)
| 시점 | 대상 | 보관 |
|---|---|---|
| 스키마 변경 배포 직전 | 전체 | 영구 |
| 주 1회 | 전체 | 4주 |
| 데모 시연 직전 | 전체 | 1개 |

---

## 6. 로그 확인 위치

| 무엇 | 어디서 |
|---|---|
| 애플리케이션 로그 | 플랫폼 대시보드 → 서비스 → **Logs** (Railway는 Deploy Logs / Render는 Logs 탭) |
| 배포(빌드) 로그 | Deploys → 해당 배포 → Build Logs |
| CI 로그/테스트 리포트 | GitHub → Actions → 실행 선택 → 아티팩트 `test-report`, `app-smoke-log` |
| 요청 추적 | 로그에서 `requestId` 필드 검색(응답 헤더 `X-Request-Id` 와 같은 값) |

**로그 형식**: 운영(prod)은 stdout 한 줄 = JSON(ECS). 예:
```json
{"@timestamp":"2026-12-17T03:45:05Z","log":{"level":"WARN","logger":"com.atlas.shop.common.PlatformErrorController"},
 "message":"error page status=404 path=/api/unknown","requestId":"47280d35-390", ...}
```
- `log.level`, `message`, `requestId`, `error.stack_trace`(5xx만) 로 검색한다.
- 로그 보존: 무료 플랜은 짧다(Railway 7일·Render 제한적). **중요 로그는 배포 직후 직접 캡처**해 둔다.

---

## 7. 무료 티어 한계 (공식 문서 + 실측)

| 항목 | Railway Free (2026-12 기준) | Render Free |
|---|---|---|
| 비용 | $5 상당 사용량/월, 카드 불필요 | 750 인스턴스시간/월 |
| RAM/CPU | 0.5GB / 1 vCPU (서비스당) | 512MB / 0.1 CPU |
| MySQL | **단일 노드 MySQL 가능(0.5GB 볼륨)** | **없음(무료 DB는 Postgres, 30일 후 만료)** |
| 슬립 | 5~10분 무트래픽 시 슬립, 다음 요청에 기동 | 15분 무트래픽 시 슬립, 재기동 약 1분 |
| 파일시스템 | 볼륨 0.5GB(DB 데이터 유지) | 휘발성(재배포/슬립 시 로컬 파일 소실) |
| SSH/셸 | 없음(무료) | 없음(무료) |
| 로그 보존 | 7일 | 제한적 |
| 롤백 | 이전 배포 재배포 | 최근 2개 배포 |

출처: railway.com/pricing, docs.railway.com/pricing/free-plan, render.com/docs/free (2026-12-17 확인).

**크레딧 계산 감각 (Railway)**: 0.5GB RAM ≈ $5/월 상당. 즉 **24시간 깨어 있으면 크레딧이 거의 소진**된다. 슬립을 허용하고(모니터 간격을 30분 이상으로) 쓰는 것이 $0 유지의 핵심이다.

---

## 8. 정기 점검 체크리스트

**배포 직후 (필수, 5분)**
- [ ] `/actuator/health/readiness` = UP
- [ ] `/products` 200 + 한글 상품명 정상 표시
- [ ] 로그인 → 장바구니 → 주문 → 결제(목 PG) 1회 완주
- [ ] 오류 응답에 `requestId` 포함, 로그에서 같은 값 검색됨
- [ ] `/api/unknown` → 404 JSON(`code`,`requestId`)
- [ ] 로그에 `ERROR`/스택트레이스 없음(스키마 validate 통과 확인)

**주 1회**
- [ ] 백업 1회 + 파일 열어 내용 확인
- [ ] UptimeRobot 다운타임 기록 확인(없으면 통과)
- [ ] 의존성 보안 경고 확인(GitHub Dependabot 알림)
- [ ] 무료 사용량(크레딧/인스턴스시간) 잔량 확인

**월 1회**
- [ ] 복구 리허설(백업 → 새 DB 복구 → 카운트 확인)
- [ ] 로그에서 5xx 발생 추이 확인(같은 원인 반복 여부)
- [ ] 이 RUNBOOK 의 "최종 갱신" 날짜와 실제 절차 일치 여부 확인

---

## 9. 장애 기록 템플릿 (면접·회고용 증거)

```
## 장애 기록 YYYY-MM-DD
- 증상: (사용자가 본 것)
- 탐지: (모니터 알림 / 직접 발견) 시각
- 영향: (기능, 사용자 범위)
- 1차 조치: (무엇을 먼저 했나)
- 원인: (근본 원인 — 로그 근거 requestId 포함)
- 복구: (롤백/수정/재배포) 시각, 소요 시간
- 재발 방지: (코드/설정/체크리스트 변경)
- 남은 숙제:
```

> 이 표를 채운 기록이 곧 "운영해 봤다"의 증거다. 장애가 없었어도 **배포·롤백·복구 리허설 기록**을 남긴다.
