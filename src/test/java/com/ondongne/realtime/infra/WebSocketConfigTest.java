package com.ondongne.realtime.infra;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WebSocketConfig 허용 출처 해석 및 등록")
class WebSocketConfigTest {

	@Test
	@DisplayName("ONDONGNE_DOMAIN만 지정하면 https 스킴을 붙여 공개 및 관리자 핸들러에 등록한다")
	void permitsHttpsDeployDomainWhenOnlyDomainIsSet() {
		PublicAlertWebSocketHandler publicHandler = mock(PublicAlertWebSocketHandler.class);
		AdminWebSocketHandler adminHandler = mock(AdminWebSocketHandler.class);
		WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
		WebSocketHandlerRegistration publicRegistration = mock(WebSocketHandlerRegistration.class);
		WebSocketHandlerRegistration adminRegistration = mock(WebSocketHandlerRegistration.class);

		when(registry.addHandler(eq(publicHandler), eq("/ws/alerts/{alertId}"))).thenReturn(publicRegistration);
		when(registry.addHandler(eq(adminHandler), eq("/ws/admin"))).thenReturn(adminRegistration);
		when(publicRegistration.setAllowedOriginPatterns(any(String[].class))).thenReturn(publicRegistration);
		when(adminRegistration.setAllowedOriginPatterns(any(String[].class))).thenReturn(adminRegistration);

		WebSocketConfig config = new WebSocketConfig(publicHandler, adminHandler, "", "ondongne.site");
		config.registerWebSocketHandlers(registry);

		ArgumentCaptor<String[]> publicOrigins = ArgumentCaptor.forClass(String[].class);
		ArgumentCaptor<String[]> adminOrigins = ArgumentCaptor.forClass(String[].class);
		verify(publicRegistration, times(1)).setAllowedOriginPatterns(publicOrigins.capture());
		verify(adminRegistration, times(1)).setAllowedOriginPatterns(adminOrigins.capture());

		assertThat(publicOrigins.getValue()).containsExactly("https://ondongne.site");
		assertThat(adminOrigins.getValue()).containsExactly("https://ondongne.site");
	}

	@Test
	@DisplayName("cors-origins와 ONDONGNE_DOMAIN을 함께 지정하면 중복 없이 모두 허용한다")
	void combinesCorsOriginsAndDeployDomainWithoutDuplicates() {
		String[] combined = WebSocketConfig.resolveAllowedOrigins("http://localhost:5173, https://ondongne.site",
				"ondongne.site/");
		assertThat(combined).containsExactly("http://localhost:5173", "https://ondongne.site");

		String[] withHttpScheme = WebSocketConfig.resolveAllowedOrigins("http://localhost:5173",
				"http://staging.ondongne.site/");
		assertThat(withHttpScheme).containsExactly("http://localhost:5173", "http://staging.ondongne.site");

		String[] blank = WebSocketConfig.resolveAllowedOrigins(" , ", "   ");
		assertThat(blank).isEmpty();
	}

}
