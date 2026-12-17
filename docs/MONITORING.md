# 모니터링 설정 절차서 (MONITORING)

> 목적: 서비스가 죽었을 때 **내가 먼저** 알게 만든다. 무료 도구만 사용.
> 최종 갱신: 2026-12-17

---

## 1. 무엇을 감시하나

| # | 감시 대상 | 엔드포인트 | 판정 |
|---|---|---|---|
| 1 | 앱 생존 + DB 연결 | `/actuator/health/readiness` | 본문에 `"status":"UP"` 포함 |
| 2 | 실제 화면 | `/products` | 본문에 `무선 이어폰` 포함(키워드) |

- `/actuator/health/readiness` 는 DB까지 확인한다(readiness 그룹). DB가 죽으면 함께 빨간불이 된다 → **앱/DB 어느 쪽인지 로그로 분기**한다(RUNBOOK §3-4).
- `/products` 키워드 검사는 "헬스는 UP인데 템플릿이 깨져 500" 같은 경우를 잡는다(서버렌더링 화면의 실질 확인).

---

## 2. UptimeRobot 무료 플랜 사실 (2026-12-17 확인)

- 무료: **모니터 50개, 최소 검사 간격 5분**, HTTP/포트/핑/키워드/API 검사, 이메일 알림, 상태 페이지 기본, 통합 5개, 카드 불필요
- **SSL 인증서 만료 감시는 유료 전용**, 알림 좌석(팀) 없음
- 거짓 알림 완화: 한 지역에서 실패하면 다른 데이터센터에서 재확인 후 알림
- 출처: https://uptimerobot.com/pricing/

---

## 3. 설정 절차 (10분)

1. **가입**: https://uptimerobot.com → Sign up(이메일만, 카드 없음) → 이메일 인증
2. **모니터 1 (헬스체크)**
   - Add New Monitor
   - Monitor Type: `HTTP(s)`
   - Friendly Name: `atlas-shop readiness`
   - URL: `https://<도메인>/actuator/health/readiness`
   - Monitoring Interval: `5 minutes` (무료 최소)
   - **Advanced → Keyword**: Type `Keyword Exists`, Value `"status":"UP"` → 저장
   - Alert Contacts: 본인 이메일 체크
3. **모니터 2 (화면 확인)**
   - Type `HTTP(s)`, URL `https://<도메인>/products`
   - Keyword: `Keyword Exists` / `무선 이어폰`
   - Interval `5 minutes`
4. **알림 받기**: My Settings → Alert Contacts → 이메일 확인(휴대폰 메일 앱 알림 켜기). Slack을 쓴다면 Integrations(무료 5개 중 1개)로 Webhook 연결.
5. **상태 페이지(선택)**: Status Pages → New → 두 모니터 추가 → 공개 URL 을 README/이력서에 첨부(면접용 근거).
6. **알림 테스트**: 모니터를 잠시 `Paused` → 다시 `Resume` 하거나, 일부러 잘못된 경로로 바꿔 1회 빨간불이 뜨는지 확인한 뒤 원복. (알림이 안 오는 모니터는 없는 것과 같다)

### 무료 슬립과 5분 간격의 충돌 (중요)
- 무료 플랜은 무트래픽이면 슬립한다(Railway 5~10분, Render 15분).
- **5분 간격 모니터는 서비스를 사실상 항상 깨워 둔다** → Railway 무료 크레딧($5/월)이 빠르게 소진되어 서비스가 멈출 수 있다.
- 권장:
  - **Railway 무료**: UptimeRobot 대신 **30~60분 간격 체커**를 쓴다(cron-job.org 무료는 분 단위 스케줄 지정 가능). 슬립을 허용하고 크레딧을 아낀다.
  - **Render 무료 / 유료 플랜**: UptimeRobot 5분 간격 그대로 사용(상시 가동이면 문제 없음).
  - 어느 쪽이든 **시연 1분 전 수동 워크업**(`/products` 한 번 열기)을 루틴에 넣는다.

---

## 4. 무료 대안 (UptimeRobot 이 싫거나 간격을 늘리고 싶을 때)

| 도구 | 무료 한도 | 특징 |
|---|---|---|
| cron-job.org | 무료, 스케줄 직접 지정(예: 30분) | 크레딧 절약형 체커로 적합. 실패 시 이메일 |
| Better Stack | 무료 10 모니터, 3분 간격 | 상태 페이지 깔끔 |
| GitHub Actions 예약 워크플로 | 공개 저장소는 무료 | 15분 크론 + `curl` 실패 시 실행 실패로 표시. 별도 계정 불필요 |

> 어떤 도구든 **알림이 실제로 오는지 1회 테스트**하는 것이 설정의 끝이다.

---

## 5. 배포 후 24시간 관찰 항목

- [ ] 첫 요청 콜드 스타트 시간 기록(초) — 시연 계획에 반영
- [ ] 5xx 발생 여부(로그 `"log":{"level":"ERROR"` 검색) — 있으면 requestId로 추적
- [ ] DB 커넥션 수(`Too many connections` 없음)
- [ ] 메모리 사용 추이(플랫폼 메트릭) — 512MB 근접 여부
- [ ] 슬립 후 첫 요청이 502 없이 성공하는지(3회 반복)
- [ ] 백업 1회 성공 + 파일 크기 0 아님

---

## 6. 알림이 왔을 때 (1분 판단)

1. `/actuator/health/readiness` 직접 열기 → UP 이면 **모니터 오탐 또는 부분 장애**(키워드 모니터 확인)
2. DOWN 이면 대시보드 로그에서 마지막 `ERROR` 확인
3. 배포 직후라면 **먼저 롤백**(RUNBOOK §4), 원인 분석은 그다음
4. 슬립 중 첫 요청 실패로 보이면 30초 뒤 재시도 → 성공하면 기록만 하고 넘어간다
5. 조치·복구 시각을 RUNBOOK §9 템플릿에 기록
