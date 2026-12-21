package com.ondongne.auth.api;

import java.security.Principal;
import java.util.Map;

import com.ondongne.auth.support.FakeKakaoOAuthClient;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-5: 시험용·카카오 로그인과 관리자 경로({@code /api/admin/**}) 권한 검사, 공개 경로 비차단을 검증한다.
 */
@AutoConfigureMockMvc
@Import(AuthAndAdminSecurityTest.AdminProbeController.class)
@DisplayName("T-5 인증·관리자 권한 검사")
class AuthAndAdminSecurityTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	FakeKakaoOAuthClient fakeKakaoClient;

	@BeforeEach
	void resetFake() {
		this.fakeKakaoClient.setNextProfile("kakao-test-1", "이웃시민");
	}

	@TestConfiguration(proxyBeanMethods = false)
	@RestController
	static class AdminProbeController {

		@GetMapping("/api/admin/security-probe")
		Map<String, Object> probe(Principal principal, @AuthenticationPrincipal AuthUser authUser) {
			return Map.of("principalName", principal.getName(), "userId", authUser.userId(), "role",
					authUser.role().name());
		}

	}

	@Test
	@DisplayName("auth 설정 조회 시 시험용·카카오 활성 여부를 내려주고 만료 토큰이 있어도 공개 경로는 열린다")
	void authConfigIsPublicAndToleratesStaleBearer() throws Exception {
		this.mockMvc.perform(get("/api/auth/config").header("Authorization", "Bearer invalid.stale.token"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.kakaoEnabled").value(true))
			.andExpect(jsonPath("$.kakaoClientId").value("test-kakao-client-id"))
			.andExpect(jsonPath("$.demoLoginEnabled").value(true));
	}

	@Test
	@DisplayName("관리자는 /api/admin/**에 허용되고 Principal.getName()은 숫자 userId 문자열이다")
	void adminIsAllowedOnAdminEndpoint() throws Exception {
		JsonNode login = demoLogin("ADMIN", 1);
		String token = login.get("accessToken").asText();
		long userId = login.get("user").get("userId").asLong();

		assertThat(login.get("user").get("role").asText()).isEqualTo("ADMIN");

		this.mockMvc.perform(get("/api/admin/security-probe").header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.principalName").value(Long.toString(userId)))
			.andExpect(jsonPath("$.userId").value(userId))
			.andExpect(jsonPath("$.role").value("ADMIN"));
	}

	@Test
	@DisplayName("일반 시민은 /api/admin/**에서 403 FORBIDDEN, 비로그인과 변조 토큰은 401 UNAUTHORIZED로 차단된다")
	void citizenAndAnonymousAreBlockedOnAdminEndpoint() throws Exception {
		this.mockMvc.perform(get("/api/admin/security-probe"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.status").value(401))
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc.perform(get("/api/admin/security-probe").header("Authorization", "Bearer invalid.token.value"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		JsonNode citizen1 = demoLogin("USER", 1);
		JsonNode citizen2 = demoLogin("USER", 2);
		assertThat(citizen1.get("user").get("userId").asLong())
			.isNotEqualTo(citizen2.get("user").get("userId").asLong());

		this.mockMvc
			.perform(get("/api/admin/security-probe")
				.header("Authorization", "Bearer " + citizen1.get("accessToken").asText()))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.status").value(403))
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
	}

	@Test
	@DisplayName("카카오 인가 코드 로그인으로 토큰 발급과 /api/users/me 복원이 동작하고 실패 시 401 KAKAO_AUTH_FAILED를 돌려준다")
	void kakaoLoginAndGetMe() throws Exception {
		this.fakeKakaoClient.setNextProfile("kakao-777", "수색이웃");
		MvcResult result = this.mockMvc
			.perform(post("/api/auth/kakao").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"auth-code-1\",\"redirectUri\":\"http://localhost:5173/auth/kakao/callback\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.user.nickname").value("수색이웃"))
			.andExpect(jsonPath("$.user.role").value("USER"))
			.andReturn();

		String token = this.jsonMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();

		this.mockMvc.perform(get("/api/users/me").header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.nickname").value("수색이웃"))
			.andExpect(jsonPath("$.role").value("USER"));

		this.mockMvc.perform(get("/api/users/me"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.fakeKakaoClient.failNext();
		this.mockMvc
			.perform(post("/api/auth/kakao").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"bad-code\",\"redirectUri\":\"http://localhost:5173/auth/kakao/callback\"}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("KAKAO_AUTH_FAILED"));

		this.mockMvc
			.perform(post("/api/auth/kakao").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"\",\"redirectUri\":\"http://localhost:5173/auth/kakao/callback\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("code"));
	}

	private JsonNode demoLogin(String role, int slot) throws Exception {
		MvcResult result = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(result.getResponse().getContentAsString());
	}

}
