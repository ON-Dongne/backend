package com.ondongne.common.config;

import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 개발 PC에서 Vite 개발 서버가 아닌 다른 출처로 API를 부를 때만 쓴다. 배포 환경은 nginx가 화면과 API를 같은
 * 출처로 묶으므로 CORS를 열지 않는다 (contracts/common.md "경로와 형식").
 */
@Configuration(proxyBeanMethods = false)
@Profile("local")
public class CorsConfig implements WebMvcConfigurer {

	private final String[] allowedOrigins;

	public CorsConfig(@Value("${ondongne.cors-origins:}") String allowedOrigins) {
		this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
			.map(String::trim)
			.filter((origin) -> !origin.isEmpty())
			.toArray(String[]::new);
	}

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		if (this.allowedOrigins.length == 0) {
			return;
		}
		registry.addMapping("/api/**")
			.allowedOrigins(this.allowedOrigins)
			.allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
			.allowedHeaders("*")
			.maxAge(3600);
	}

}
