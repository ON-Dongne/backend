package com.ondongne.common.logging;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * API 요청 한 건마다 메서드, 경로 템플릿, 상태 코드, 소요 시간만 남긴다 (research 1-8, FR-025).
 *
 * <p>쿼리 문자열에는 시민 좌표가 들어가므로 남기지 않는다. 실제 경로 대신 {@code /api/alerts/{alertId}} 같은
 * 템플릿을 쓰고, 맞는 핸들러가 없으면 {@code (unmatched)}로 적는다. 요청·응답 본문은 읽지 않는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLogFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger("ondongne.request");

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long started = System.nanoTime();
		try {
			chain.doFilter(request, response);
		}
		finally {
			long elapsedMs = (System.nanoTime() - started) / 1_000_000;
			Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
			log.info("{} {} {} {}ms", request.getMethod(), (pattern != null) ? pattern : "(unmatched)",
					response.getStatus(), elapsedMs);
		}
	}

}
