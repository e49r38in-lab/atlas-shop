package com.atlas.shop.web;

import com.atlas.shop.common.SessionMemberResolver;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** 모든 Thymeleaf 화면에 로그인 회원 정보를 자동으로 넣어 준다. */
@ControllerAdvice(basePackages = "com.atlas.shop.web")
public class GlobalModelAdvice {

    private final SessionMemberResolver sessionMemberResolver;

    public GlobalModelAdvice(SessionMemberResolver sessionMemberResolver) {
        this.sessionMemberResolver = sessionMemberResolver;
    }

    @ModelAttribute("loginMemberName")
    public String loginMemberName(HttpSession session) {
        return sessionMemberResolver.currentMemberName(session);
    }

    @ModelAttribute("isAdmin")
    public boolean isAdmin(HttpSession session) {
        return sessionMemberResolver.isAdmin(session);
    }

    @ModelAttribute("loginMemberId")
    public Long loginMemberId(HttpSession session) {
        return sessionMemberResolver.memberId(session).orElse(null);
    }
}
