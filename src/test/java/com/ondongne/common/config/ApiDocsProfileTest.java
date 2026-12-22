package com.ondongne.common.config;

import java.nio.file.Path;

import com.ondongne.alert.application.SeedInitializer;
import com.ondongne.support.PostgresTestBase;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API 문서(Swagger UI)는 {@code local}에서만 열리고 {@code prod}에서는 404다 (001 research 1-9).
 *
 * <p>DB는 다른 통합 테스트와 같이 쓴다. 여기서 시드가 먼저 만들어지면 사진이 임시 폴더에 남아 다른 테스트가 찾지
 * 못하므로 시드 초기화는 막아 둔다.
 */
@AutoConfigureMockMvc
@DisplayName("API 문서 공개 범위")
class ApiDocsProfileTest extends PostgresTestBase {

	@TempDir
	static Path uploadDir;

	@MockitoBean
	SeedInitializer seedInitializer;

	@DynamicPropertySource
	static void requiredProperties(DynamicPropertyRegistry registry) {
		registry.add("ondongne.upload-dir", () -> uploadDir.toString());
		registry.add("ondongne.auth.jwt-secret", () -> "api-docs-test-jwt-secret-key-at-least-32-bytes");
		// local·prod는 test 프로필을 끄므로 수집기가 켜지고 개발 PC .env의 공공·OpenAI 키를 읽는다. 밖으로 나가지 않게 막는다
		registry.add("ondongne.sync.enabled", () -> "false");
		registry.add("ondongne.sync.disaster-sms.service-key", () -> "");
		registry.add("ondongne.sync.safe182.esntl-id", () -> "");
		registry.add("ondongne.sync.safe182.auth-key", () -> "");
		registry.add("ondongne.sync.kakao-local.rest-api-key", () -> "");
		registry.add("openai.api-key", () -> "");
	}

	@Nested
	@ActiveProfiles(profiles = "local", inheritProfiles = false)
	@DisplayName("local")
	class Local {

		@Autowired
		MockMvc mockMvc;

		@ParameterizedTest(name = "{0} → {1}")
		@CsvSource({ "/api/alerts, 200|400", "/api/alerts/{alertId}, 200|400|404",
				"/api/alerts/{alertId}/photo, 200|400|404" })
		@DisplayName("001 공개 API와 계약의 응답 코드가 문서에 있다")
		void documentsPublicAlertApis(String path, String codes) throws Exception {
			this.mockMvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.paths['" + path + "'].get.summary").isNotEmpty())
				.andExpect(jsonPath("$.paths['" + path + "'].get.responses.keys()",
						containsInAnyOrder(codes.split("\\|"))));
		}

		@Test
		@DisplayName("화면이 열린다")
		void uiIsOpen() throws Exception {
			this.mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
		}

	}

	@Nested
	@ActiveProfiles(profiles = "prod", inheritProfiles = false)
	@DisplayName("prod")
	class Prod {

		@Autowired
		MockMvc mockMvc;

		@ParameterizedTest
		@ValueSource(strings = { "/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html" })
		@DisplayName("문서 주소와 화면이 모두 404다")
		void docsAreClosed(String path) throws Exception {
			this.mockMvc.perform(get(path))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		}

	}

}
