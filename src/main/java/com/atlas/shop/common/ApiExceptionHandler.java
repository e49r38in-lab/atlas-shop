package com.atlas.shop.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * REST API(/api/**) 전용 예외 응답. 화면 컨트롤러는 ErrorPageHandler가 따로 처리한다.
 *
 * 운영 원칙
 * - 4xx(사용자 잘못)는 warn 로그 한 줄. 스택트레이스는 남기지 않는다(로그 소음 방지).
 * - 5xx(서버 잘못)는 error 로그 + 스택트레이스. 알림·장애 대응의 1차 신호다.
 * - 응답 본문에는 내부 예외 메시지를 노출하지 않고 requestId만 싣는다.
 */
@RestControllerAdvice(basePackages = "com.atlas.shop.api")
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiErrorResponse> handleApi(ApiException e) {
        if (e.getStatus().is5xxServerError()) {
            log.error("api error status={} code={}", e.getStatus().value(), e.getCode(), e);
        } else {
            log.warn("api rejected status={} code={} message={}", e.getStatus().value(), e.getCode(), e.getMessage());
        }
        return ResponseEntity.status(e.getStatus())
                .body(ApiErrorResponse.of(e.getCode(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(this::describe)
                .collect(Collectors.joining(", "));
        if (message.isBlank()) {
            message = "입력값이 올바르지 않습니다.";
        }
        log.warn("api validation failed: {}", message);
        return ResponseEntity.badRequest().body(ApiErrorResponse.of("VALIDATION_ERROR", message));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<ApiErrorResponse> handleBadInput(Exception e) {
        log.warn("api bad input: {}", e.getClass().getSimpleName());
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.of("INVALID_REQUEST", "요청 형식이 올바르지 않습니다."));
    }

    /** 없는 API 경로(예: /api/unknown)는 500이 아니라 404 JSON으로 돌려준다. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(NoResourceFoundException e) {
        log.warn("api not found: {}", e.getResourcePath());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of("NOT_FOUND", "요청한 API를 찾을 수 없습니다."));
    }

    private String describe(FieldError error) {
        return error.getField() + ": " + error.getDefaultMessage();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception e) {
        log.error("unhandled api exception", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiErrorResponse.of("INTERNAL_ERROR", "서버 오류가 발생했습니다."));
    }
}
