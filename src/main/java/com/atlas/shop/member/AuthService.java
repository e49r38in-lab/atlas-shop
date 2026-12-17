package com.atlas.shop.member;

import com.atlas.shop.common.ApiException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(MemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    @Transactional
    public Member signup(AuthDtos.SignupRequest request) {
        String email = request.email().trim().toLowerCase();
        if (memberRepository.existsByEmail(email)) {
            throw ApiException.conflict("EMAIL_ALREADY_EXISTS", "이미 가입된 이메일입니다.");
        }
        Member member = new Member(email, passwordEncoder.encode(request.password()), request.name().trim(), Role.MEMBER);
        return memberRepository.save(member);
    }

    @Transactional(readOnly = true)
    public Member login(AuthDtos.LoginRequest request) {
        Member member = memberRepository.findByEmail(request.email().trim().toLowerCase())
                .orElseThrow(() -> ApiException.unauthorized("INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다."));
        if (!passwordEncoder.matches(request.password(), member.getPasswordHash())) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        return member;
    }

    /** 시드/내부용: 비밀번호를 해시해서 회원을 직접 만든다. */
    @Transactional
    public Member createMember(String email, String rawPassword, String name, Role role) {
        Member member = new Member(email.toLowerCase(), passwordEncoder.encode(rawPassword), name, role);
        return memberRepository.save(member);
    }
}
