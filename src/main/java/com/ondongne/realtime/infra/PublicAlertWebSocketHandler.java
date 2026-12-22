package com.ondongne.realtime.infra;

import java.net.URI;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 공개 경보 실시간 WebSocket 핸들러 ({@code /ws/alerts/{alertId}}).
 * 인증 없이 접속 가능하며 DENSITY_UPDATED, ALERT_RELEASED 이벤트만 수신한다.
 */
@Component
public class PublicAlertWebSocketHandler extends TextWebSocketHandler {

	private static final String ATTR_ALERT_ID = "alertId";

	private static final CloseStatus CLOSE_NOT_FOUND = new CloseStatus(4404, "ALERT_NOT_FOUND");

	private final AlertQueryService alertQueryService;

	private final WebSocketSessionRegistry sessionRegistry;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	public PublicAlertWebSocketHandler(AlertQueryService alertQueryService, WebSocketSessionRegistry sessionRegistry,
			JsonMapper jsonMapper, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.sessionRegistry = sessionRegistry;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) {
		Long alertId = extractAlertId(session.getUri());
		if (alertId == null || alertId <= 0) {
			this.sessionRegistry.closeSafe(session, CLOSE_NOT_FOUND);
			return;
		}
		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			if (this.alertQueryService.isReleased(alertId)) {
				OffsetDateTime now = OffsetDateTime.now(this.clock)
					.atZoneSameInstant(TimeConfig.KST)
					.toOffsetDateTime()
					.truncatedTo(ChronoUnit.MICROS);
				String payload = this.jsonMapper.writeValueAsString(
						Map.of("type", "ALERT_RELEASED", "alertId", alertId, "releasedAt", now));
				this.sessionRegistry.sendSafe(session, payload);
				this.sessionRegistry.closeSafe(session, CloseStatus.NORMAL);
			}
			else {
				this.sessionRegistry.closeSafe(session, CLOSE_NOT_FOUND);
			}
			return;
		}
		session.getAttributes().put(ATTR_ALERT_ID, alertId);
		this.sessionRegistry.addPublicSession(alertId, session);
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) {
		try {
			JsonNode node = this.jsonMapper.readTree(message.getPayload());
			if (node != null && "PING".equals(node.path("type").asText())) {
				this.sessionRegistry.sendSafe(session, "{\"type\":\"PONG\"}");
			}
		}
		catch (RuntimeException ignored) {
			// 공개 채널의 잘못된 하트비트 프레임은 무시한다.
		}
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		unregister(session);
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		unregister(session);
		this.sessionRegistry.closeSafe(session, CloseStatus.SERVER_ERROR);
	}

	private void unregister(WebSocketSession session) {
		Object value = session.getAttributes().get(ATTR_ALERT_ID);
		if (value instanceof Long alertId) {
			this.sessionRegistry.removePublicSession(alertId, session);
		}
	}

	static Long extractAlertId(URI uri) {
		if (uri == null || uri.getPath() == null) {
			return null;
		}
		String path = uri.getPath();
		String prefix = "/ws/alerts/";
		int idx = path.indexOf(prefix);
		if (idx < 0) {
			return null;
		}
		String segment = path.substring(idx + prefix.length());
		int slash = segment.indexOf('/');
		if (slash >= 0) {
			return null;
		}
		try {
			return Long.parseLong(segment);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

}
