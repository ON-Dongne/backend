package com.ondongne.auth.infra;

import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * C2 경로별 보안 정책 (contracts/auth.md, research.md 2-2절).
 * {@code http.cors(Customizer.withDefaults())}로 {@code CorsConfig}와 preflight를 연동한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtAuthenticationFilter,
			JsonSecurityHandlers jsonSecurityHandlers) throws Exception {
		return http.cors(Customizer.withDefaults())
			.csrf(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.formLogin(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.exceptionHandling((ex) -> ex.authenticationEntryPoint(jsonSecurityHandlers)
				.accessDeniedHandler(jsonSecurityHandlers))
			.authorizeHttpRequests((auth) -> auth.dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC)
				.permitAll()
				.requestMatchers("/api/auth/**")
				.permitAll()
				.requestMatchers("/ws/**")
				.permitAll()
				.requestMatchers(HttpMethod.GET, "/api/alerts", "/api/alerts/*", "/api/alerts/*/photo",
						"/api/alerts/*/density", "/api/alerts/*/roads", "/api/status/**")
				.permitAll()
				// 알림은 로그인 없이 휴대폰마다 켜고 끈다 (007 contracts/push-api.md 7장)
				.requestMatchers(HttpMethod.GET, "/api/push/config")
				.permitAll()
				.requestMatchers(HttpMethod.PUT, "/api/push/subscription")
				.permitAll()
				.requestMatchers(HttpMethod.POST, "/api/push/subscription/status", "/api/push/subscription/off")
				.permitAll()
				// API 문서(Swagger UI). local에서만 켜지고 prod에서는 404다 (001 research 1-9)
				.requestMatchers(HttpMethod.GET, "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
				.permitAll()
				.requestMatchers("/api/admin/**")
				.hasRole("ADMIN")
				.requestMatchers("/api/**")
				.authenticated()
				.anyRequest()
				.authenticated())
			.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
			.build();
	}

}
