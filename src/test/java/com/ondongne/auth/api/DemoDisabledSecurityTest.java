package com.ondongne.auth.api;

import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-5 스위치 차단: {@code ondongne.auth.demo-enabled=false}인 설정에서는 설정 응답에서 비노출되고 요청도
 * {@code 403 DEMO_LOGIN_DISABLED}로 거부된다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "ondongne.auth.demo-enabled=false")
@DisplayName("T-5 시험용 로그인 비활성 스위치 차단")
class DemoDisabledSecurityTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Test
	@DisplayName("스위치 비활성 시 demoLoginEnabled=false이고 시민·관리자 시험용 로그인 요청을 모두 거부한다")
	void demoLoginIsRejectedWhenDisabled() throws Exception {
		this.mockMvc.perform(get("/api/auth/config"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.demoLoginEnabled").value(false));

		this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":1}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.status").value(403))
			.andExpect(jsonPath("$.code").value("DEMO_LOGIN_DISABLED"));

		this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"ADMIN\",\"slot\":1}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("DEMO_LOGIN_DISABLED"));
	}

}
