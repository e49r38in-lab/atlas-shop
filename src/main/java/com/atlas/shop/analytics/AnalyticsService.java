package com.atlas.shop.analytics;

import com.atlas.shop.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Behavior Analytics 서비스.
 *  - ingest   : sendBeacon/fetch 로 들어온 단건 또는 배치(배열 / {events:[...]}) 이벤트를 검증 후 적재
 *  - summary  : 상품별(또는 전체) 섹션 노출 수 · 평균 체류 시간(ms) · 클릭 수 집계
 */
@Service
public class AnalyticsService {

    public static final int MAX_BATCH_SIZE = 100;
    public static final int MAX_SESSION_ID_LENGTH = 100;
    public static final int MAX_SECTION_NAME_LENGTH = 80;
    public static final int MAX_METADATA_LENGTH = 2000;

    private final UserBehaviorLogRepository behaviorLogRepository;
    private final ObjectMapper objectMapper;

    public AnalyticsService(UserBehaviorLogRepository behaviorLogRepository, ObjectMapper objectMapper) {
        this.behaviorLogRepository = behaviorLogRepository;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------
    // 이벤트 적재
    // ------------------------------------------------------------------

    /**
     * @param memberId          세션에 로그인한 회원 ID(비로그인이면 null). 클라이언트가 보낸 memberId는 신뢰하지 않는다.
     * @param defaultSessionId  이벤트에 sessionId가 없을 때 대체할 값(HTTP 세션 ID)
     * @param payload           단건 객체 / 객체 배열 / {"events":[...]} 중 하나
     */
    @Transactional
    public AnalyticsDtos.IngestResponse ingest(Long memberId, String defaultSessionId, JsonNode payload) {
        List<JsonNode> nodes = flatten(payload);
        List<UserBehaviorLog> logs = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            logs.add(toEntity(nodes.get(i), i, memberId, defaultSessionId));
        }
        behaviorLogRepository.saveAll(logs);
        return new AnalyticsDtos.IngestResponse(logs.size());
    }

    private List<JsonNode> flatten(JsonNode payload) {
        if (payload == null || payload.isNull() || payload.isMissingNode()) {
            throw ApiException.badRequest("INVALID_EVENT", "이벤트 본문이 비어 있습니다.");
        }
        List<JsonNode> nodes = new ArrayList<>();
        if (payload.isArray()) {
            payload.values().forEach(nodes::add);
        } else if (payload.isObject() && payload.has("events") && payload.get("events").isArray()) {
            payload.get("events").values().forEach(nodes::add);
        } else if (payload.isObject()) {
            nodes.add(payload);
        } else {
            throw ApiException.badRequest("INVALID_EVENT", "이벤트는 JSON 객체 또는 객체 배열이어야 합니다.");
        }
        if (nodes.isEmpty()) {
            throw ApiException.badRequest("EMPTY_EVENTS", "전송할 이벤트가 없습니다.");
        }
        if (nodes.size() > MAX_BATCH_SIZE) {
            throw ApiException.badRequest("TOO_MANY_EVENTS",
                    "한 번에 최대 " + MAX_BATCH_SIZE + "건까지 전송할 수 있습니다.");
        }
        return nodes;
    }

    private UserBehaviorLog toEntity(JsonNode node, int index, Long memberId, String defaultSessionId) {
        if (node == null || !node.isObject()) {
            throw ApiException.badRequest("INVALID_EVENT", prefix(index) + "이벤트는 JSON 객체여야 합니다.");
        }

        String rawEventType = text(node, "eventType");
        BehaviorEventType type = BehaviorEventType.fromCode(rawEventType)
                .orElseThrow(() -> ApiException.badRequest("INVALID_EVENT_TYPE",
                        prefix(index) + "eventType이 올바르지 않습니다. 허용값: " + BehaviorEventType.allowedCodes()
                                + (rawEventType == null ? " (eventType 누락)" : " (받은 값: " + rawEventType + ")")));

        String sessionId = text(node, "sessionId");
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = (defaultSessionId == null || defaultSessionId.isBlank()) ? "anonymous" : defaultSessionId;
        }
        sessionId = sessionId.trim();
        if (sessionId.length() > MAX_SESSION_ID_LENGTH) {
            throw ApiException.badRequest("INVALID_EVENT",
                    prefix(index) + "sessionId는 " + MAX_SESSION_ID_LENGTH + "자 이하여야 합니다.");
        }

        Long productId = longField(node, "productId", "INVALID_EVENT", index);
        if (productId != null && productId <= 0) {
            throw ApiException.badRequest("INVALID_EVENT", prefix(index) + "productId는 양수여야 합니다.");
        }

        String sectionName = text(node, "sectionName");
        if (sectionName != null) {
            sectionName = sectionName.trim();
            if (sectionName.isEmpty()) {
                sectionName = null;
            } else if (sectionName.length() > MAX_SECTION_NAME_LENGTH) {
                throw ApiException.badRequest("INVALID_EVENT",
                        prefix(index) + "sectionName은 " + MAX_SECTION_NAME_LENGTH + "자 이하여야 합니다.");
            }
        }

        Long dwellMs = longField(node, "dwellMs", "INVALID_DWELL_MS", index);
        if (dwellMs != null && dwellMs < 0) {
            throw ApiException.badRequest("INVALID_DWELL_MS", prefix(index) + "dwellMs는 0 이상이어야 합니다.");
        }
        if (type == BehaviorEventType.SECTION_DWELL_TIME && dwellMs == null) {
            throw ApiException.badRequest("DWELL_MS_REQUIRED",
                    prefix(index) + "section_dwell_time 이벤트에는 dwellMs가 필요합니다.");
        }

        String metadataJson = metadata(node, index);
        return new UserBehaviorLog(sessionId, memberId, productId, type.code(), sectionName, dwellMs, metadataJson);
    }

    /** 문자열 필드 읽기. 없거나 null이면 null, 컨테이너(객체/배열)면 400. */
    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber() || value.isBoolean()) {
            return value.asString();
        }
        throw ApiException.badRequest("INVALID_EVENT", "필드 '" + field + "'는 문자열이어야 합니다.");
    }

    /** 정수 필드 읽기(정수 숫자 또는 숫자 문자열 허용). 없거나 null이면 null. */
    private Long longField(JsonNode node, String field, String errorCode, int index) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (value.isIntegralNumber()) {
            return value.longValue();
        }
        if (value.isString()) {
            String raw = value.asString().trim();
            if (raw.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw ApiException.badRequest(errorCode, prefix(index) + field + "는 정수여야 합니다.");
            }
        }
        throw ApiException.badRequest(errorCode, prefix(index) + field + "는 정수여야 합니다.");
    }

    /**
     * metadata(JSON 객체/배열 등)는 JSON 문자열로 직렬화해 저장한다.
     * metadataJson(이미 직렬화된 JSON 문자열)도 허용하되, 유효한 JSON인지 검사한다.
     */
    private String metadata(JsonNode node, int index) {
        JsonNode meta = node.get("metadata");
        if (meta != null && !meta.isNull() && !meta.isMissingNode()) {
            String json;
            try {
                json = objectMapper.writeValueAsString(meta);
            } catch (Exception e) {
                throw ApiException.badRequest("INVALID_METADATA", prefix(index) + "metadata를 직렬화할 수 없습니다.");
            }
            if (json.length() > MAX_METADATA_LENGTH) {
                throw metadataTooLong(index);
            }
            return json;
        }

        JsonNode metaJson = node.get("metadataJson");
        if (metaJson == null || metaJson.isNull() || metaJson.isMissingNode()) {
            return null;
        }
        if (!metaJson.isString()) {
            throw ApiException.badRequest("INVALID_METADATA", prefix(index) + "metadataJson은 JSON 문자열이어야 합니다.");
        }
        String raw = metaJson.asString().trim();
        if (raw.isEmpty()) {
            return null;
        }
        if (raw.length() > MAX_METADATA_LENGTH) {
            throw metadataTooLong(index);
        }
        try {
            objectMapper.readTree(raw);
        } catch (Exception e) {
            throw ApiException.badRequest("INVALID_METADATA", prefix(index) + "metadataJson이 올바른 JSON이 아닙니다.");
        }
        return raw;
    }

    private ApiException metadataTooLong(int index) {
        return ApiException.badRequest("METADATA_TOO_LONG",
                prefix(index) + "metadata는 " + MAX_METADATA_LENGTH + "자 이하여야 합니다.");
    }

    private String prefix(int index) {
        return "events[" + index + "] ";
    }

    // ------------------------------------------------------------------
    // 섹션별 요약 집계
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public AnalyticsDtos.SummaryResponse summary(Long productId) {
        if (productId != null && productId <= 0) {
            throw ApiException.badRequest("INVALID_REQUEST", "productId는 양수여야 합니다.");
        }
        List<Object[]> rows = behaviorLogRepository.aggregateBySection(
                BehaviorEventType.SECTION_IMPRESSION.code(),
                BehaviorEventType.SECTION_DWELL_TIME.code(),
                BehaviorEventType.CLICK_EVENT.code(),
                productId);

        List<AnalyticsDtos.SectionSummary> sections = new ArrayList<>(rows.size());
        long totalImpressions = 0;
        long totalClicks = 0;
        for (Object[] row : rows) {
            String sectionName = (String) row[0];
            long impressions = toLong(row[1]);
            long clicks = toLong(row[2]);
            long dwellSamples = toLong(row[3]);
            long dwellTotalMs = toLong(row[4]);
            double avgDwellMs = dwellSamples == 0
                    ? 0.0
                    : Math.round((dwellTotalMs * 10.0) / dwellSamples) / 10.0;
            sections.add(new AnalyticsDtos.SectionSummary(
                    sectionName, impressions, clicks, dwellSamples, avgDwellMs));
            totalImpressions += impressions;
            totalClicks += clicks;
        }
        sections.sort(Comparator.comparingLong(AnalyticsDtos.SectionSummary::impressions).reversed()
                .thenComparing(Comparator.comparingLong(AnalyticsDtos.SectionSummary::clicks).reversed())
                .thenComparing(AnalyticsDtos.SectionSummary::sectionName));

        long totalEvents = productId == null
                ? behaviorLogRepository.count()
                : behaviorLogRepository.countByProductId(productId);

        return new AnalyticsDtos.SummaryResponse(
                productId, totalEvents, totalImpressions, totalClicks, List.copyOf(sections));
    }

    private long toLong(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
