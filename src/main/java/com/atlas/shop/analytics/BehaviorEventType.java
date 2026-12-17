package com.atlas.shop.analytics;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 행동 추적 이벤트 타입.
 * DB(user_behavior_logs.event_type)에는 소문자 코드로 저장한다.
 *  - section_impression : 상세 화면의 섹션이 뷰포트에 노출됨
 *  - section_dwell_time : 섹션이 뷰포트에 머문 시간(dwell_ms)
 *  - click_event        : 섹션 안의 링크/버튼 클릭
 *  - funnel_step        : 구매 퍼널 단계 진입(상품 조회 -> 장바구니 담기 등)
 */
public enum BehaviorEventType {
    SECTION_IMPRESSION("section_impression"),
    SECTION_DWELL_TIME("section_dwell_time"),
    CLICK_EVENT("click_event"),
    FUNNEL_STEP("funnel_step");

    private final String code;

    BehaviorEventType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** 클라이언트가 보낸 문자열을 정규화(trim + 소문자)해 이벤트 타입으로 변환한다. */
    public static Optional<BehaviorEventType> fromCode(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String normalized = raw.trim().toLowerCase();
        return Arrays.stream(values())
                .filter(type -> type.code.equals(normalized))
                .findFirst();
    }

    public static String allowedCodes() {
        return Arrays.stream(values())
                .map(BehaviorEventType::code)
                .collect(Collectors.joining(", "));
    }
}
