package com.atlas.shop.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

/** Thymeleaf 화면 컨트롤러(com.atlas.shop.web) 전용 오류 페이지 처리. */
@ControllerAdvice(basePackages = "com.atlas.shop.web")
public class ErrorPageHandler {

    private static final Logger log = LoggerFactory.getLogger(ErrorPageHandler.class);

    @ExceptionHandler(ApiException.class)
    public ModelAndView handleApiException(ApiException e) {
        if (e.getStatus().is5xxServerError()) {
            log.error("page error status={} code={}", e.getStatus().value(), e.getCode(), e);
        } else {
            log.warn("page rejected status={} code={} message={}", e.getStatus().value(), e.getCode(), e.getMessage());
        }
        return view(e.getStatus(), e.getCode(), e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ModelAndView handleUnexpected(Exception e) {
        log.error("unhandled page exception", e);
        return view(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "요청을 처리하는 중 문제가 발생했습니다.");
    }

    private ModelAndView view(HttpStatus status, String code, String message) {
        ModelAndView mav = new ModelAndView("error");
        mav.setStatus(status);
        mav.addObject("status", status.value());
        mav.addObject("code", code);
        mav.addObject("message", message);
        mav.addObject("requestId", RequestIdFilter.currentId());
        return mav;
    }
}
