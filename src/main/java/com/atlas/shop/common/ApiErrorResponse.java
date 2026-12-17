package com.atlas.shop.common;

/**
 * API 오류 응답의 단일 형태.
 * requestId는 서버 로그와 사용자가 본 오류를 이어 주는 값이다(문의·장애 대응 시 로그에서 바로 찾는다).
 */
public record ApiErrorResponse(String code, String message, String requestId) {

    public ApiErrorResponse(String code, String message) {
        this(code, message, RequestIdFilter.currentId());
    }

    public static ApiErrorResponse of(String code, String message) {
        return new ApiErrorResponse(code, message, RequestIdFilter.currentId());
    }
}
