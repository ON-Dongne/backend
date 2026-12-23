package com.ondongne.push.api;

import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T028: 시연 휴대폰 등록과 보낸 대수는 관리자만 (T-5의 권한).
 */
@AutoConfigureMockMvc
@DisplayName("T028 관리자 알림 API")
class AdminPushControllerTest extends PushTestSupport {

	@Autowired
	MockMvc mockMvc;

	@Test
	@DisplayName("T-5 관리자가 아니면 등록할 수 없고 표시가 그대로다")
	void onlyAdmin() throws Exception {
		String phone = device(0.5, 1);
		demo(phone, "true", null).andExpect(status().isUnauthorized());
		demo(phone, "true", login("USER")).andExpect(status().isForbidden());
		this.mockMvc.perform(get("/api/admin/push/alerts/1").header("Authorization", "Bearer " + login("USER")))
			.andExpect(status().isForbidden());
		assertThat(demoCount()).isZero();
	}

	@Test
	@DisplayName("관리자는 시연 휴대폰을 등록하고 푼다. 켜지 않은 휴대폰이면 404다")
	void adminRegisters() throws Exception {
		String phone = device(0.5, 2);
		String admin = login("ADMIN");
		demo(phone, "true", admin).andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.demoDevice").value(true))
			.andExpect(jsonPath("$.radiusKm").value(2));
		assertThat(demoCount()).isEqualTo(1);
		demo(phone, "false", admin).andExpect(status().isOk()).andExpect(jsonPath("$.demoDevice").value(false));

		demo("https://fcm.googleapis.com/unknown", "true", admin).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("PUSH_DEVICE_NOT_FOUND"));
		demo(phone, "null", admin).andExpect(status().isBadRequest());
	}

	@Test
	@DisplayName("보낸 대수만 주고, 알린 적이 없는 경보는 모두 0이다")
	void counts() throws Exception {
		device(0.5, 1);
		device(0.6, 1);
		long alertId = alert("SAFE182");
		this.planner.planAlerts();
		String admin = login("ADMIN");
		expectCounts(alertId, admin, 0, 2);
		this.sender.sendDue();
		expectCounts(alertId, admin, 2, 0);
		expectCounts(987654321, admin, 0, 0);
	}

	private void expectCounts(long alertId, String token, int sent, int waiting) throws Exception {
		this.mockMvc.perform(get("/api/admin/push/alerts/" + alertId).header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(content().json("""
					{"alertId":%d,"sent":%d,"failed":0,"waiting":%d,"releasedSent":0,"releasedFailed":0}"""
				.formatted(alertId, sent, waiting), JsonCompareMode.STRICT));
	}

	private ResultActions demo(String endpoint, String value, String token) throws Exception {
		var request = put("/api/admin/push/demo-device").contentType(MediaType.APPLICATION_JSON)
			.content("{\"endpoint\":\"" + endpoint + "\",\"demoDevice\":" + value + "}");
		return this.mockMvc.perform((token == null) ? request : request.header("Authorization", "Bearer " + token));
	}

	private String login(String role) throws Exception {
		String response = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return JsonMapper.shared().readTree(response).get("accessToken").asString();
	}

	private int demoCount() {
		return this.jdbc.queryForObject("SELECT count(*) FROM push_devices WHERE demo_device", Integer.class);
	}

}
