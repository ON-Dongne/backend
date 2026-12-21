package com.ondongne.realtime.infra;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 원시 JSON 텍스트 프레임 WebSocket 엔드포인트 등록 (contracts/realtime.md).
 * 허용 출처는 {@code ondongne.cors-origins} 와 배포 도메인 {@code ONDONGNE_DOMAIN} 설정으로 제한한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

	private final PublicAlertWebSocketHandler publicHandler;

	private final AdminWebSocketHandler adminHandler;

	private final String[] allowedOrigins;

	public WebSocketConfig(PublicAlertWebSocketHandler publicHandler, AdminWebSocketHandler adminHandler,
			@Value("${ondongne.cors-origins:}") String corsOrigins,
			@Value("${ONDONGNE_DOMAIN:}") String deployDomain) {
		this.publicHandler = publicHandler;
		this.adminHandler = adminHandler;
		this.allowedOrigins = resolveAllowedOrigins(corsOrigins, deployDomain);
	}

	static String[] resolveAllowedOrigins(String corsOrigins, String deployDomain) {
		Set<String> origins = new LinkedHashSet<>();
		if (corsOrigins != null) {
			Arrays.stream(corsOrigins.split(","))
				.map(String::trim)
				.filter((origin) -> !origin.isEmpty())
				.forEach(origins::add);
		}
		if (deployDomain != null) {
			String domain = deployDomain.trim().replaceAll("/+$", "");
			if (!domain.isEmpty()) {
				String lower = domain.toLowerCase(Locale.ROOT);
				String normalized = (lower.startsWith("http://") || lower.startsWith("https://")) ? domain
						: "https://" + domain;
				origins.add(normalized);
			}
		}
		return origins.toArray(String[]::new);
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		registry.addHandler(this.publicHandler, "/ws/alerts/{alertId}")
			.setAllowedOriginPatterns(this.allowedOrigins);
		registry.addHandler(this.adminHandler, "/ws/admin")
			.setAllowedOriginPatterns(this.allowedOrigins);
	}

}
