package com.ondongne.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * API 문서(Swagger UI)의 제목과 설명 (001 research 1-9). 로그인 인증 표시는 002가 더한다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("local")
public class OpenApiConfig {

	@Bean
	OpenAPI ondongneOpenApi() {
		return new OpenAPI().info(new Info().title("ON동네 API")
			.version("v1")
			.description("로컬에서 API를 불러 보는 확인용 화면이다. API의 기준은 artifact 저장소의 "
					+ "`specs/*/contracts/`이고, 둘이 다르면 `contracts/`가 맞다."));
	}

}
