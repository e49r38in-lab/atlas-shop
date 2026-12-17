package com.atlas.shop.common;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.ModelAndView;

/**
 * 컨테이너·필터 단계에서 발생하는 오류(404 잘못된 경로, 405, 필터 예외 등)까지 포함해
 * 모든 오류 응답을 한 가지 형태로 통일한다.
 *
 * - /api/** 또는 JSON 을 요청한 클라이언트  → ApiErrorResponse JSON(code, message, requestId)
 * - 그 외(브라우저 화면)                    → error.html (요청 ID 표시)
 *
 * 기본 BasicErrorController 는 Spring 기본 형태(timestamp/error/path)를 내보내 requestId가 빠지므로 대체한다.
 */
@Controller
public class PlatformErrorController implements ErrorController {

    private static final Logger log = LoggerFactory.getLogger(PlatformErrorController.class);

    @RequestMapping("${server.error.path:${error.path:/error}}")
    public Object handleError(HttpServletRequest request) {
        HttpStatus status = resolveStatus(request);
        String path = (String) request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String exception = (String) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION_TYPE);
        String requestId = RequestIdFilter.currentId();

        // 5xx 는 서버 잘못 → error 로그. 4xx 는 사용자 잘못 → warn 한 줄.
        if (status.is5xxServerError()) {
            log.error("error page status={} path={} exception={}", status.value(), path, exception);
        } else {
            log.warn("error page status={} path={}", status.value(), path);
        }

        String code = codeOf(status);
        boolean isApiPath = path != null && path.startsWith("/api/");
        String message = messageOf(status, isApiPath);
        boolean wantsJson = isApiPath || acceptsJson(request);

        if (wantsJson) {
            return ResponseEntity.status(status)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ApiErrorResponse(code, message, requestId));
        }
        ModelAndView mav = new ModelAndView("error");
        mav.setStatus(status);
        mav.addObject("status", status.value());
        mav.addObject("code", code);
        mav.addObject("message", message);
        mav.addObject("requestId", requestId);
        return mav;
    }

    private HttpStatus resolveStatus(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        if (code instanceof Integer value) {
            HttpStatus resolved = HttpStatus.resolve(value);
            if (resolved != null) {
                return resolved;
            }
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    private boolean acceptsJson(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains(MediaType.APPLICATION_JSON_VALUE)
                && !accept.contains(MediaType.TEXT_HTML_VALUE);
    }

    private String codeOf(HttpStatus status) {
        return switch (status) {
            case NOT_FOUND -> "NOT_FOUND";
            case METHOD_NOT_ALLOWED -> "METHOD_NOT_ALLOWED";
            case BAD_REQUEST -> "INVALID_REQUEST";
            case UNAUTHORIZED -> "LOGIN_REQUIRED";
            case FORBIDDEN -> "FORBIDDEN";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "REQUEST_ERROR";
        };
    }

    private String messageOf(HttpStatus status, boolean isApiPath) {
        return switch (status) {
            case NOT_FOUND -> isApiPath ? "요청한 API를 찾을 수 없습니다." : "요청한 페이지를 찾을 수 없습니다.";
            case METHOD_NOT_ALLOWED -> "허용되지 않은 요청 방식입니다.";
            case BAD_REQUEST -> "요청 형식이 올바르지 않습니다.";
            default -> status.is5xxServerError()
                    ? "요청을 처리하는 중 문제가 발생했습니다."
                    : "요청을 처리할 수 없습니다.";
        };
    }
}
