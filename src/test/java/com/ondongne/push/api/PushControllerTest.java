package com.ondongne.push.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.push.infra.PushTestKeys;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T008: 알림 켜기, 바꾸기, 상태, 끄기와 등록 제한(T-8), 끄면 지우기(T-4). 카카오와 전달 서비스는 부르지 않는다. 값은 모두 가상이다.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T008 알림 등록 API")
class PushControllerTest extends PostgresTestBase {

	private static final PushTestKeys KEYS = PushTestKeys.create();

	private static final String PHONE_KEY = PushTestKeys.create().publicKey();

	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	private static final String CODE = "1199910100";

	private static final String NAME = "서울 가상구 가상동";

	private static final String OTHER_CODE = "1199910200";

	private static final String OTHER_NAME = "서울 가상구 다른동";

	@DynamicPropertySource
	static void pushKeys(DynamicPropertyRegistry registry) {
		registry.add("ondongne.push.public-key", KEYS::publicKey);
		registry.add("ondongne.push.private-key", KEYS::privateKey);
		registry.add("ondongne.push.subject", () -> "https://ondongne.test");
	}

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcTemplate jdbc;

	@MockitoBean
	KakaoGeocoder geocoder;

	/** 시험마다 다른 IP와 주소를 써서 횟수 제한이 섞이지 않게 한다. */
	private String ip;

	private String endpoint;

	@BeforeEach
	void setUp() {
		this.ip = UUID.randomUUID().toString();
		this.endpoint = "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID();
		given(this.geocoder.findRegion(NAME)).willReturn(Optional.of(
				new KakaoGeocoder.Region(CODE, NAME, new BigDecimal("37.566000"), new BigDecimal("126.978000"))));
		given(this.geocoder.findRegion(OTHER_NAME)).willReturn(Optional.of(new KakaoGeocoder.Region(OTHER_CODE,
				OTHER_NAME, new BigDecimal("37.576000"), new BigDecimal("126.988000"))));
	}

	@AfterEach
	void cleanUp() {
		this.jdbc.update("DELETE FROM push_devices");
	}

	@Test
	@DisplayName("설정은 공개 키를 주고 저장하지 못하게 한다")
	void config() throws Exception {
		this.mockMvc.perform(get("/api/push/config"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.enabled").value(true))
			.andExpect(jsonPath("$.publicKey").value(KEYS.publicKey()));
	}

	@Test
	@DisplayName("로그인 없이 켜고 상태를 보고 바꾸고 끈다. 응답에 주소와 키가 없다")
	void turnOnChangeAndOff() throws Exception {
		register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.enabled").value(true))
			.andExpect(jsonPath("$.regionCode").value(CODE))
			.andExpect(jsonPath("$.regionName").value(NAME))
			.andExpect(jsonPath("$.radiusKm").value(2))
			.andExpect(jsonPath("$.demoDevice").value(false))
			.andExpect(content().string(not(containsString("fcm.googleapis.com"))))
			.andExpect(content().string(not(containsString(PHONE_KEY))));
		assertThat(this.jdbc.queryForObject("SELECT region_lat FROM push_devices", BigDecimal.class))
			.isEqualByComparingTo("37.566000");

		register(this.endpoint, OTHER_CODE, OTHER_NAME, "5").andExpect(status().isOk());
		assertThat(count()).isEqualTo(1);
		this.mockMvc.perform(body(post("/api/push/subscription/status"), endpointJson()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.regionName").value(OTHER_NAME))
			.andExpect(jsonPath("$.radiusKm").value(5));

		// 알림을 보낸 기록이 있어도 끄면 함께 지워진다 (T-4)
		this.jdbc.update("""
				INSERT INTO push_deliveries (device_id, alert_id, topic, with_person)
				SELECT device_id, 1, 'topic', true FROM push_devices
				""");
		this.mockMvc.perform(body(post("/api/push/subscription/off"), endpointJson())).andExpect(status().isNoContent());
		assertThat(count()).isZero();
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM push_deliveries", Integer.class)).isZero();

		this.mockMvc.perform(body(post("/api/push/subscription/off"), endpointJson())).andExpect(status().isNoContent());
		this.mockMvc.perform(body(post("/api/push/subscription/status"), endpointJson()))
			.andExpect(status().isOk())
			.andExpect(content().json("{\"enabled\":false}", org.springframework.test.json.JsonCompareMode.STRICT));
	}

	@Test
	@DisplayName("같은 값으로 다시 등록하면 동네를 정한 시각과 시연 휴대폰 표시가 그대로다")
	void sameValuesKeepRegionSetAt() throws Exception {
		register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk());
		this.jdbc.update("UPDATE push_devices SET region_set_at = '2026-12-01T00:00:00+09:00', demo_device = true");
		OffsetDateTime before = regionSetAt();

		register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk()).andExpect(jsonPath("$.demoDevice").value(true));
		assertThat(regionSetAt()).isEqualTo(before);

		register(this.endpoint, CODE, NAME, "3").andExpect(status().isOk()).andExpect(jsonPath("$.demoDevice").value(true));
		OffsetDateTime afterRadius = regionSetAt();
		assertThat(afterRadius).isAfter(before);

		register(this.endpoint, OTHER_CODE, OTHER_NAME, "3").andExpect(status().isOk());
		assertThat(regionSetAt()).isAfter(afterRadius);
	}

	@Test
	@DisplayName("만료되거나 틀린 로그인 토큰이 붙어 와도 똑같이 된다")
	void ignoresLoginToken() throws Exception {
		this.mockMvc
			.perform(body(put("/api/push/subscription"), registerJson(this.endpoint, CODE, NAME, "2"))
				.header("X-Real-IP", this.ip)
				.header("Authorization", "Bearer invalid.stale.token"))
			.andExpect(status().isOk());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://evil.example.com/send", "http://fcm.googleapis.com/send",
			"https://fcm.googleapis.com:8443/send", "https://user@fcm.googleapis.com/send", "https://10.0.0.1/send",
			"https://localhost/send", "https://169.254.169.254/latest", "https://fcm.googleapis.com.evil.example/send",
			"https://evilpush.apple.com/send", "https://push.apple.com/send", "not a url", "file:///etc/passwd" })
	@DisplayName("T-8 허용하지 않은 전달 서비스 주소는 카카오를 부르지 않고 거절한다")
	void rejectsUnknownService(String address) throws Exception {
		register(address, CODE, NAME, "2").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("PUSH_SERVICE_NOT_ALLOWED"));
		verify(this.geocoder, never()).findRegion(anyString());
		assertThat(count()).isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://web.push.apple.com/abc", "https://updates.push.services.mozilla.com/wpush/v2/abc",
			"https://wns2-example.notify.windows.com/w/?token=abc", "https://fcm.googleapis.com:443/send/abc" })
	@DisplayName("T-8 브라우저가 쓰는 전달 서비스는 받는다")
	void acceptsKnownServices(String address) throws Exception {
		register(address, CODE, NAME, "2").andExpect(status().isOk());
	}

	@Test
	@DisplayName("T-8 같은 IP의 31번째 등록은 429이고 카카오를 부르지 않는다. 다른 IP는 된다")
	void limitsRegistrations() throws Exception {
		for (int i = 0; i < 30; i++) {
			register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk());
		}
		org.mockito.Mockito.clearInvocations(this.geocoder);
		String retryAfter = register(this.endpoint, CODE, NAME, "2").andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
			.andReturn()
			.getResponse()
			.getHeader("Retry-After");
		assertThat(Integer.parseInt(retryAfter)).isBetween(1, 600);
		verify(this.geocoder, never()).findRegion(anyString());

		this.ip = UUID.randomUUID().toString();
		register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk());
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "radiusKm, 4, OUT_OF_RANGE", "radiusKm, null, REQUIRED", "regionName, \"\", REQUIRED",
			"regionCode, null, REQUIRED", "keys.auth, \"abc\", INVALID_FORMAT", "keys.p256dh, \"abc\", INVALID_FORMAT",
			"keys.p256dh, OFF_CURVE, INVALID_FORMAT", "endpoint, null, REQUIRED" })
	@DisplayName("틀린 값은 항목 이름과 이유만 알려 준다")
	void rejectsInvalidInput(String field, String value, String reason) throws Exception {
		String replaced = value.equals("OFF_CURVE") ? "\"" + PushTestKeys.offCurve() + "\"" : value;
		String key = "\"" + field.substring(field.lastIndexOf('.') + 1) + "\":";
		String json = registerJson(this.endpoint, CODE, NAME, "2")
			.replaceFirst(key + "(\"[^\"]*\"|\\d+)", java.util.regex.Matcher.quoteReplacement(key + replaced));

		this.mockMvc.perform(body(put("/api/push/subscription"), json).header("X-Real-IP", this.ip))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value(field))
			.andExpect(jsonPath("$.fieldErrors[0].reason").value(reason));
		assertThat(count()).isZero();
	}

	@Test
	@DisplayName("동 코드가 다르거나 없는 동이면 400, 카카오가 답하지 않으면 503이다")
	void checksRegion() throws Exception {
		register(this.endpoint, OTHER_CODE, NAME, "2").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("REGION_NOT_FOUND"));
		register(this.endpoint, CODE, "없는동", "2").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("REGION_NOT_FOUND"));

		given(this.geocoder.findRegion(NAME)).willThrow(new IllegalStateException("down"));
		register(this.endpoint, CODE, NAME, "2").andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("PUSH_UNAVAILABLE"));
		assertThat(count()).isZero();
	}

	@Test
	@DisplayName("로그에 주소, 키, 동네가 없고 거절한 전달 서비스는 호스트만 남는다")
	void logsNoPersonalValues(CapturedOutput output) throws Exception {
		register(this.endpoint, CODE, NAME, "2").andExpect(status().isOk());
		register("https://new-browser.example.com/secret-path", CODE, NAME, "2").andExpect(status().isBadRequest());

		assertThat(output).contains("push register rejected reason=SERVICE host=new-browser.example.com")
			.doesNotContain("secret-path", this.endpoint, PHONE_KEY, NAME, this.ip);
	}

	private ResultActions register(String address, String code, String name, String radius) throws Exception {
		return this.mockMvc.perform(
				body(put("/api/push/subscription"), registerJson(address, code, name, radius)).header("X-Real-IP", this.ip));
	}

	private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String json) {
		return request.contentType(MediaType.APPLICATION_JSON).content(json);
	}

	private String endpointJson() {
		return "{\"endpoint\":\"" + this.endpoint + "\"}";
	}

	private static String registerJson(String address, String code, String name, String radius) {
		return """
				{"endpoint":"%s","keys":{"p256dh":"%s","auth":"%s"},"regionCode":"%s","regionName":"%s","radiusKm":%s}"""
			.formatted(address, PHONE_KEY, AUTH, code, name, radius);
	}

	private OffsetDateTime regionSetAt() {
		return this.jdbc.queryForObject("SELECT region_set_at FROM push_devices", OffsetDateTime.class);
	}

	private int count() {
		return this.jdbc.queryForObject("SELECT count(*) FROM push_devices", Integer.class);
	}

}
