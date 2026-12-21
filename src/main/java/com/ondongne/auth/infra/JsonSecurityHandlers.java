package com.ondongne.auth.infra;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.ondongne.common.error.ErrorCode;
import com.ondongne.common.error.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * 시큐리티 인증·인가 실패를 001 공통 {@link ErrorResponse} 형식으로 직렬화한다 (Spring Boot 4 Jackson 3).
 */
@Component
public class JsonSecurityHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

	private final JsonMapper jsonMapper;

	public JsonSecurityHandlers(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException authException) throws IOException {
		writeError(response, ErrorCode.UNAUTHORIZED);
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
			AccessDeniedException accessDeniedException) throws IOException {
		writeError(response, ErrorCode.FORBIDDEN);
	}

	private void writeError(HttpServletResponse response, ErrorCode code) throws IOException {
		if (response.isCommitted()) {
			return;
		}
		response.setStatus(code.status().value());
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		this.jsonMapper.writeValue(response.getWriter(), ErrorResponse.of(code));
	}

}
