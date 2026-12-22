package com.ondongne.realtime.infra;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.auth.application.JwtTokenService;
import com.ondongne.auth.domain.UserRole;
import jakarta.annotation.PreDestroy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 관리자 관제 실시간 WebSocket 핸들러 ({@code /ws/admin}).
 * 연결 직후 5초 이내에 첫 프레임 {@code { "type": "AUTH", "token": "..." }}를 검증한다.
 * 쿼리 파라미터 토큰은 사용하지 않으며, 토큰 원문은 절대 로그에 남기지 않는다.
 */
@Component
public class AdminWebSocketHandler extends TextWebSocketHandler {

	public static final long AUTH_TIMEOUT_SECONDS = 5L;

	public static final CloseStatus CLOSE_UNAUTHORIZED = new CloseStatus(4401, "UNAUTHORIZED");

	public static final CloseStatus CLOSE_FORBIDDEN = new CloseStatus(4403, "FORBIDDEN");

	private static final String ATTR_AUTHENTICATED = "adminAuthenticated";

	private final JwtTokenService jwtTokenService;

	private final WebSocketSessionRegistry sessionRegistry;

	private final JsonMapper jsonMapper;

	private final ConcurrentHashMap<String, ScheduledFuture<?>> pendingTimeouts = new ConcurrentHashMap<>();

	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor((runnable) -> {
		Thread thread = new Thread(runnable, "ws-admin-auth-timeout");
		thread.setDaemon(true);
		return thread;
	});

	public AdminWebSocketHandler(JwtTokenService jwtTokenService, WebSocketSessionRegistry sessionRegistry,
			JsonMapper jsonMapper) {
		this.jwtTokenService = jwtTokenService;
		this.sessionRegistry = sessionRegistry;
		this.jsonMapper = jsonMapper;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) {
		ScheduledFuture<?> future = this.scheduler.schedule(() -> {
			this.pendingTimeouts.remove(session.getId());
			if (!Boolean.TRUE.equals(session.getAttributes().get(ATTR_AUTHENTICATED))) {
				this.sessionRegistry.closeSafe(session, CLOSE_UNAUTHORIZED);
			}
		}, AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		this.pendingTimeouts.put(session.getId(), future);
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) {
		if (Boolean.TRUE.equals(session.getAttributes().get(ATTR_AUTHENTICATED))) {
			handleAuthenticatedMessage(session, message);
			return;
		}
		handleAuthHandshake(session, message);
	}

	private void handleAuthHandshake(WebSocketSession session, TextMessage message) {
		cancelTimeout(session.getId());
		JsonNode node;
		try {
			node = this.jsonMapper.readTree(message.getPayload());
		}
		catch (RuntimeException ex) {
			this.sessionRegistry.closeSafe(session, CLOSE_UNAUTHORIZED);
			return;
		}
		if (node == null || !"AUTH".equals(node.path("type").asText())) {
			this.sessionRegistry.closeSafe(session, CLOSE_UNAUTHORIZED);
			return;
		}
		String token = node.path("token").asText("");
		if (token.isBlank()) {
			this.sessionRegistry.closeSafe(session, CLOSE_UNAUTHORIZED);
			return;
		}
		Optional<AuthUser> parsed = this.jwtTokenService.parse(token);
		if (parsed.isEmpty()) {
			this.sessionRegistry.closeSafe(session, CLOSE_UNAUTHORIZED);
			return;
		}
		if (parsed.get().role() != UserRole.ADMIN) {
			this.sessionRegistry.closeSafe(session, CLOSE_FORBIDDEN);
			return;
		}
		session.getAttributes().put(ATTR_AUTHENTICATED, Boolean.TRUE);
		this.sessionRegistry.addAdminSession(session);
		this.sessionRegistry.sendSafe(session, "{\"type\":\"AUTH_OK\"}");
	}

	private void handleAuthenticatedMessage(WebSocketSession session, TextMessage message) {
		try {
			JsonNode node = this.jsonMapper.readTree(message.getPayload());
			if (node != null && "PING".equals(node.path("type").asText())) {
				this.sessionRegistry.sendSafe(session, "{\"type\":\"PONG\"}");
			}
		}
		catch (RuntimeException ignored) {
			// 잘못된 하트비트 프레임은 무시한다.
		}
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		cleanup(session);
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		cleanup(session);
		this.sessionRegistry.closeSafe(session, CloseStatus.SERVER_ERROR);
	}

	private void cleanup(WebSocketSession session) {
		cancelTimeout(session.getId());
		this.sessionRegistry.removeAdminSession(session);
	}

	private void cancelTimeout(String sessionId) {
		ScheduledFuture<?> future = this.pendingTimeouts.remove(sessionId);
		if (future != null) {
			future.cancel(false);
		}
	}

	@PreDestroy
	public void shutdown() {
		this.scheduler.shutdownNow();
	}

}
