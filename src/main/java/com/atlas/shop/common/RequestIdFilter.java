package com.atlas.shop.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 요청마다 상관관계 ID(requestId)를 부여하고 MDC + 응답 헤더 + 오류 응답에 싣는다.
 *
 * - 프록시/로드밸런서가 보낸 X-Request-Id가 있으면 그대로 이어 쓴다(Render·Cloudflare 등은 자체 ID를 넣는다).
 * - 없으면 짧은 UUID를 만든다.
 * - 값은 [A-Za-z0-9_-] 8~64자만 허용한다(로그 인젝션 방지). 규칙에 안 맞으면 새로 만든다.
 * - 구조화 로그(logging.structured.format.console=ecs)에서 requestId 필드로 그대로 남는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    private static final Pattern SAFE = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String requestId = (StringUtils.hasText(incoming) && SAFE.matcher(incoming).matches())
                ? incoming
                : UUID.randomUUID().toString().substring(0, 12);
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** 지금 요청의 requestId(없으면 "-"). 오류 응답 본문에 넣을 때 쓴다. */
    public static String currentId() {
        String id = MDC.get(MDC_KEY);
        return id == null ? "-" : id;
    }

    /**
     * 오류 디스패치(/error)에서도 필터를 다시 타게 해서, 컨테이너 단계 오류 응답에도 같은 requestId가 실리게 한다.
     * (기본값은 오류 디스패치를 건너뛰기 때문에 MDC가 이미 비어 있다.)
     */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
