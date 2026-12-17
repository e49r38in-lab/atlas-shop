# syntax=docker/dockerfile:1.7
#
# atlas-shop 운영 이미지 (멀티스테이지)
#   1) build   : JDK 21 + Gradle wrapper 로 bootJar 생성 (테스트는 CI에서 이미 수행)
#   2) runtime : JRE 21 (Ubuntu jammy) 위에 jar만 복사, non-root(uid 10001)로 실행
#
# 빌드:  docker build -t atlas-shop:local .
# 실행:  docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=prod \
#          -e DB_URL='jdbc:mysql://host:3306/atlas_shop?useSSL=true' \
#          -e DB_USERNAME=... -e DB_PASSWORD=... atlas-shop:local

########## 1) build ##########
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /build

# 빌드 스크립트와 의존성 정의만 먼저 복사 → 의존성 레이어 캐시 재사용
COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew \
 && ./gradlew --no-daemon --quiet dependencies > /dev/null 2>&1 || true

# 소스 복사 후 실행 가능한 jar 생성 (테스트는 CI 단계에서 수행하므로 여기서는 생략)
COPY src ./src
RUN ./gradlew --no-daemon clean bootJar -x test \
 && cp build/libs/atlas-shop-*.jar /build/app.jar \
 && ls -lh /build/app.jar

########## 2) runtime ##########
FROM eclipse-temurin:21-jre-jammy AS runtime

# 헬스체크용 curl만 설치하고 캐시는 지운다(이미지 크기 최소화)
# hadolint ignore=DL3008  # curl 버전 고정은 기반 이미지 보안패치와 충돌하므로 고정하지 않는다
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 app \
 && useradd --system --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin app

WORKDIR /app
COPY --from=build --chown=app:app /build/app.jar /app/app.jar

# 업로드 디렉터리(운영에서는 volume/오브젝트 스토리지로 대체)
RUN mkdir -p /app/uploads && chown -R app:app /app

USER 10001
EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Seoul" \
    PORT=8080

# readiness: DB까지 준비됐는지 확인 (liveness와 분리)
# hadolint ignore=DL3025  # ${PORT} 환경변수 확장이 필요해 shell form 을 쓴다
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
  CMD curl -fsS "http://127.0.0.1:${PORT:-8080}/actuator/health/readiness" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
