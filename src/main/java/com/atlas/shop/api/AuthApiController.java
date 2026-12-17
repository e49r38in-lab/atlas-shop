package com.atlas.shop.api;

import com.atlas.shop.common.SessionConst;
import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.member.AuthDtos;
import com.atlas.shop.member.AuthService;
import com.atlas.shop.member.Member;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthApiController {

    private final AuthService authService;
    private final SessionMemberResolver sessionMemberResolver;

    public AuthApiController(AuthService authService, SessionMemberResolver sessionMemberResolver) {
        this.authService = authService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    @PostMapping("/signup")
    public ResponseEntity<AuthDtos.MemberResponse> signup(@Valid @RequestBody AuthDtos.SignupRequest request) {
        Member member = authService.signup(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(AuthDtos.MemberResponse.from(member));
    }

    @PostMapping("/login")
    public AuthDtos.MemberResponse login(@Valid @RequestBody AuthDtos.LoginRequest request, HttpServletRequest httpRequest) {
        Member member = authService.login(request);
        HttpSession session = httpRequest.getSession(true);
        session.setAttribute(SessionConst.LOGIN_MEMBER_ID, member.getId());
        return AuthDtos.MemberResponse.from(member);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest) {
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public AuthDtos.MemberResponse me(HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return AuthDtos.MemberResponse.from(member);
    }
}
