package com.ondongne.realtime.infra;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * 실시간 WebSocket 연결 레지스트리 (C6).
 * 공개 경보 채널(/ws/alerts/{alertId})과 인증 완료된 관리자 채널(/ws/admin)을 분리 관리한다.
 */
@Component
public class WebSocketSessionRegistry {

	private static final Logger log = LoggerFactory.getLogger(WebSocketSessionRegistry.class);

	private final ConcurrentHashMap<Long, Set<WebSocketSession>> publicSessions = new ConcurrentHashMap<>();

	private final Set<WebSocketSession> adminSessions = ConcurrentHashMap.newKeySet();

	public void addPublicSession(long alertId, WebSocketSession session) {
		this.publicSessions.computeIfAbsent(alertId, (ignored) -> ConcurrentHashMap.newKeySet()).add(session);
	}

	public void removePublicSession(long alertId, WebSocketSession session) {
		Set<WebSocketSession> sessions = this.publicSessions.get(alertId);
		if (sessions == null) {
			return;
		}
		sessions.remove(session);
		if (sessions.isEmpty()) {
			this.publicSessions.remove(alertId, sessions);
		}
	}

	public void addAdminSession(WebSocketSession session) {
		this.adminSessions.add(session);
	}

	public void removeAdminSession(WebSocketSession session) {
		this.adminSessions.remove(session);
	}

	public void broadcastToAlert(long alertId, String jsonPayload) {
		Set<WebSocketSession> sessions = this.publicSessions.get(alertId);
		if (sessions == null || sessions.isEmpty()) {
			return;
		}
		for (WebSocketSession session : Set.copyOf(sessions)) {
			if (!sendSafe(session, jsonPayload)) {
				removePublicSession(alertId, session);
			}
		}
	}

	public void broadcastToAlertAndClose(long alertId, String jsonPayload) {
		Set<WebSocketSession> sessions = this.publicSessions.remove(alertId);
		if (sessions == null || sessions.isEmpty()) {
			return;
		}
		for (WebSocketSession session : sessions) {
			sendSafe(session, jsonPayload);
			closeSafe(session, CloseStatus.NORMAL);
		}
	}

	public void broadcastToAdmins(String jsonPayload) {
		if (this.adminSessions.isEmpty()) {
			return;
		}
		for (WebSocketSession session : Set.copyOf(this.adminSessions)) {
			if (!sendSafe(session, jsonPayload)) {
				this.adminSessions.remove(session);
			}
		}
	}

	public boolean sendSafe(WebSocketSession session, String jsonPayload) {
		if (session == null || !session.isOpen()) {
			return false;
		}
		try {
			synchronized (session) {
				if (!session.isOpen()) {
					return false;
				}
				session.sendMessage(new TextMessage(jsonPayload));
				return true;
			}
		}
		catch (IOException | IllegalStateException ex) {
			log.debug("ws send failed type={}", ex.getClass().getSimpleName());
			return false;
		}
	}

	public void closeSafe(WebSocketSession session, CloseStatus status) {
		if (session == null || !session.isOpen()) {
			return;
		}
		try {
			synchronized (session) {
				if (session.isOpen()) {
					session.close(status);
				}
			}
		}
		catch (IOException | IllegalStateException ex) {
			log.debug("ws close failed type={}", ex.getClass().getSimpleName());
		}
	}

}
