package com.ondongne.push.api;

import com.ondongne.push.infra.PushTestKeys;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T008: 서명 키가 없는 서버. 화면은 {@code enabled=false}를 보고 알림과 관련된 것을 숨긴다.
 */
@AutoConfigureMockMvc
@DisplayName("T008 서명 키가 없을 때")
class PushDisabledTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Test
	@DisplayName("설정은 꺼짐이고 켜기는 503, 끄기는 된다")
	void disabled() throws Exception {
		this.mockMvc.perform(get("/api/push/config"))
			.andExpect(status().isOk())
			.andExpect(content().json("{\"enabled\":false,\"publicKey\":null}", JsonCompareMode.STRICT));
		this.mockMvc
			.perform(put("/api/push/subscription").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"endpoint":"https://fcm.googleapis.com/x","keys":{"p256dh":"%s","auth":"BTBZMqHH6r4Tts7J_aSIgg"},
						 "regionCode":"1199910100","regionName":"서울 가상구 가상동","radiusKm":2}"""
					.formatted(PushTestKeys.create().publicKey())))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("PUSH_UNAVAILABLE"));
		this.mockMvc
			.perform(post("/api/push/subscription/off").contentType(MediaType.APPLICATION_JSON)
				.content("{\"endpoint\":\"https://fcm.googleapis.com/x\"}"))
			.andExpect(status().isNoContent());
	}

}
