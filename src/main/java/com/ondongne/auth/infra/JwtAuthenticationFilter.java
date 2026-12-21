package com.ondongne.auth.infra;

import java.io.IOException;
import java.util.List;

import com.ondongne.auth.application.JwtTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code Authorization: Bearer <token>}을 검증해 보안 컨텍스트를 채운다.
 * 토큰이 만료·손상된 경우에도 바로 401을 쓰지 않고 컨텍스트만 비운 뒤 통과시켜, 공개 조회 경로({@code permitAll})가
 * 오래된 토큰 때문에 막히지 않게 한다(헌법 I). 보호 경로는 {@link JsonSecurityHandlers}가 401로 차단한다.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

	private static final String BEARER_PREFIX = "Bearer ";

	private final JwtTokenService jwtTokenService;

	public JwtAuthenticationFilter(JwtTokenService jwtTokenService) {
		this.jwtTokenService = jwtTokenService;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		String header = request.getHeader(HttpHeaders.AUTHORIZATION);
		if (header != null && header.startsWith(BEARER_PREFIX)) {
			String token = header.substring(BEARER_PREFIX.length()).trim();
			if (!token.isEmpty()) {
				this.jwtTokenService.parse(token).ifPresentOrElse((authUser) -> {
					var authorities = List.of(new SimpleGrantedAuthority(authUser.role().authority()));
					var authentication = new UsernamePasswordAuthenticationToken(authUser, null, authorities);
					SecurityContextHolder.getContext().setAuthentication(authentication);
				}, SecurityContextHolder::clearContext);
			}
			else {
				SecurityContextHolder.clearContext();
			}
		}
		filterChain.doFilter(request, response);
	}

}
