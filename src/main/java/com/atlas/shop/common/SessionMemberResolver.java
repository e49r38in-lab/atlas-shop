package com.atlas.shop.common;

import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.member.Role;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 세션에 저장된 로그인 회원 ID를 실제 Member로 풀어 주는 헬퍼. */
@Component
public class SessionMemberResolver {

    private final MemberRepository memberRepository;

    public SessionMemberResolver(MemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    public Optional<Long> memberId(HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        Object value = session.getAttribute(SessionConst.LOGIN_MEMBER_ID);
        if (value instanceof Long id) {
            return Optional.of(id);
        }
        return Optional.empty();
    }

    public Optional<Member> currentMember(HttpSession session) {
        return memberId(session).flatMap(memberRepository::findById);
    }

    public String currentMemberName(HttpSession session) {
        return currentMember(session).map(Member::getName).orElse(null);
    }

    public boolean isAdmin(HttpSession session) {
        return currentMember(session).map(m -> m.getRole() == Role.ADMIN).orElse(false);
    }

    /** REST API용: 로그인하지 않았으면 401. */
    public Member requireLogin(HttpSession session) {
        Member member = currentMember(session)
                .orElseThrow(() -> ApiException.unauthorized("LOGIN_REQUIRED", "로그인이 필요합니다."));
        return member;
    }

    /** REST API용: 관리자가 아니면 403. */
    public Member requireAdmin(HttpSession session) {
        Member member = requireLogin(session);
        if (member.getRole() != Role.ADMIN) {
            throw ApiException.forbidden("ADMIN_ONLY", "관리자 권한이 필요합니다.");
        }
        return member;
    }
}
