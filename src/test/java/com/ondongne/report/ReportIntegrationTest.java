package com.ondongne.report;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.report.application.ReportPurgeService;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-4, T-5: 목격 제보 등록 검증, 관리자 전용 권한 차단, 최신순 목록, 사진 열람, 양방향 상태 되돌리기(Q3=A),
 * 관제 연동 지표를 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-4/T-5 목격 제보 등록, 관리자 전용 피드 및 상태 되돌리기")
class ReportIntegrationTest extends PostgresTestBase {

	private static final byte[] PNG_BYTES = { (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	ReportPurgeService reportPurgeService;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	JdbcTemplate jdbcTemplate;

	private Long targetAlertId;

	private Long releasedAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert target = Alert.issueTest(false, "서울특별시 강남구 역삼동", "역삼역 2번 출구", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), "[실종경보] 제보 테스트 경보", now.minusMinutes(30), null);
		this.targetAlertId = this.alertRepository.saveAndFlush(target).getId();

		Alert released = Alert.issueTest(false, "서울특별시 서초구 서초동", "강남역 9번 출구", new BigDecimal("37.497900"),
				new BigDecimal("127.027600"), "[실종경보] 해제된 제보 테스트 경보", now.minusHours(2), null);
		released.release(now.minusHours(1));
		this.releasedAlertId = this.alertRepository.saveAndFlush(released).getId();
	}

	@AfterEach
	void tearDown() {
		if (this.targetAlertId != null) {
			this.reportPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchPurgeService.purgeByAlertId(this.targetAlertId);
			this.alertRepository.deleteById(this.targetAlertId);
		}
		if (this.releasedAlertId != null) {
			this.reportPurgeService.purgeByAlertId(this.releasedAlertId);
			this.alertRepository.deleteById(this.releasedAlertId);
		}
		this.searchSessionRepository.deleteAll();
	}

	@Test
	@DisplayName("T-4: 비로그인 401, 해제 경보 409, 공백 메모 400, 허용 외 사진 400, 5MB 초과 413, 정상 JSON/멀티파트 201")
	void reportCreationValidationAndAuth() throws Exception {
		String citizen = demoToken("USER", 1);

		// 비로그인 -> 401
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "lat": 37.501200, "lng": 127.037800, "memo": "비로그인 테스트 메모" }
						"""))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		// 해제 경보 -> 409 ALERT_RELEASED (저장 0건)
		this.mockMvc
			.perform(post("/api/alerts/" + this.releasedAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "lat": 37.501200, "lng": 127.037800, "memo": "해제 경보 제보 시도" }
						"""))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));
		assertThat(reportCount(this.releasedAlertId)).isZero();

		// 공백 메모 -> 400 INVALID_INPUT
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "lat": 37.501200, "lng": 127.037800, "memo": "   " }
						"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));

		// 허용 외 사진 형식 -> 400 UNSUPPORTED_PHOTO_FORMAT
		MockMultipartFile gifFile = new MockMultipartFile("photo", "bad.gif", "image/gif",
				"GIF89a".getBytes(StandardCharsets.US_ASCII));
		this.mockMvc
			.perform(multipart("/api/alerts/" + this.targetAlertId + "/reports").file(gifFile)
				.param("memo", "잘못된 형식 사진")
				.param("lat", "37.501200")
				.param("lng", "127.037800")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("UNSUPPORTED_PHOTO_FORMAT"));

		// 5MB 초과 사진 -> 413 PAYLOAD_TOO_LARGE
		byte[] oversize = new byte[(5 * 1024 * 1024) + 1024];
		MockMultipartFile bigFile = new MockMultipartFile("photo", "big.png", "image/png", oversize);
		this.mockMvc
			.perform(multipart("/api/alerts/" + this.targetAlertId + "/reports").file(bigFile)
				.param("memo", "용량 초과 사진")
				.param("lat", "37.501200")
				.param("lng", "127.037800")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isContentTooLarge())
			.andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

		// 정상 JSON 등록 -> 201 (비공개 필드 미포함)
		MvcResult jsonRes = this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "lat": 37.501234, "lng": 127.037891, "seenAt": "2026-12-21T21:35:00+09:00", "memo": "횡단보도 앞 목격" }
						"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.alertId").value(this.targetAlertId))
			.andReturn();
		JsonNode createdJson = this.jsonMapper.readTree(jsonRes.getResponse().getContentAsString());
		assertThat(createdJson.propertyNames()).containsExactlyInAnyOrder("reportId", "alertId", "createdAt");

		// 정상 멀티파트 사진 등록 -> 201
		MockMultipartFile pngFile = new MockMultipartFile("photo", "sighting.png", "image/png", PNG_BYTES);
		this.mockMvc
			.perform(multipart("/api/alerts/" + this.targetAlertId + "/reports").file(pngFile)
				.param("memo", "공원 입구 사진 제보")
				.param("lat", "37.501500")
				.param("lng", "127.038000")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.alertId").value(this.targetAlertId));

		assertThat(reportCount(this.targetAlertId)).isEqualTo(2);
	}

	@Test
	@DisplayName("T-5: 비로그인 401, 시민 403 차단 / 관리자 최신순 목록, 사진 열람, 양방향 상태 되돌리기와 지표 정확성")
	void adminOnlyAccessAndReversibleStatusTransitions() throws Exception {
		String citizen = demoToken("USER", 2);
		String admin = demoToken("ADMIN", 1);

		// 진행 중 수색 1명 생성
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/searches")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated());

		// 제보 1 (JSON), 제보 2 (사진 포함)
		MvcResult r1 = this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{ "lat": 37.501100, "lng": 127.037100, "memo": "첫 번째 제보" }
						"""))
			.andExpect(status().isCreated())
			.andReturn();
		long firstReportId = this.jsonMapper.readTree(r1.getResponse().getContentAsString()).get("reportId").asLong();

		MockMultipartFile pngFile = new MockMultipartFile("photo", "second.png", "image/png", PNG_BYTES);
		MvcResult r2 = this.mockMvc
			.perform(multipart("/api/alerts/" + this.targetAlertId + "/reports").file(pngFile)
				.param("memo", "두 번째 사진 제보")
				.param("lat", "37.501200")
				.param("lng", "127.037200")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated())
			.andReturn();
		long secondReportId = this.jsonMapper.readTree(r2.getResponse().getContentAsString()).get("reportId").asLong();

		// 비로그인 401 차단
		this.mockMvc.perform(get("/api/admin/alerts/" + this.targetAlertId + "/reports"))
			.andExpect(status().isUnauthorized());
		this.mockMvc.perform(get("/api/admin/reports/" + secondReportId + "/photo"))
			.andExpect(status().isUnauthorized());
		this.mockMvc
			.perform(patch("/api/admin/reports/" + firstReportId + "/status").contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"FORWARDED\"}"))
			.andExpect(status().isUnauthorized());
		this.mockMvc.perform(get("/api/admin/metrics")).andExpect(status().isUnauthorized());

		// 일반 시민 403 차단
		this.mockMvc
			.perform(get("/api/admin/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isForbidden());
		this.mockMvc
			.perform(get("/api/admin/reports/" + secondReportId + "/photo")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isForbidden());
		this.mockMvc
			.perform(patch("/api/admin/reports/" + firstReportId + "/status")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"FORWARDED\"}"))
			.andExpect(status().isForbidden());
		this.mockMvc.perform(get("/api/admin/metrics").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isForbidden());

		// 관리자 최신순 목록 조회
		this.mockMvc
			.perform(get("/api/admin/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + admin))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.unhandledCount").value(2))
			.andExpect(jsonPath("$.reports[0].reportId").value(secondReportId))
			.andExpect(jsonPath("$.reports[0].hasPhoto").value(true))
			.andExpect(jsonPath("$.reports[0].photoUrl").value("/api/admin/reports/" + secondReportId + "/photo"))
			.andExpect(jsonPath("$.reports[1].reportId").value(firstReportId))
			.andExpect(jsonPath("$.reports[1].hasPhoto").value(false));

		// 관리자 사진 열람
		this.mockMvc
			.perform(get("/api/admin/reports/" + secondReportId + "/photo")
				.header("Authorization", "Bearer " + admin))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(content().contentType(MediaType.IMAGE_PNG))
			.andExpect(content().bytes(PNG_BYTES));

		// 지표 초기값 (activeSearchers=1, unhandledReports=2)
		this.mockMvc
			.perform(get("/api/admin/metrics").param("alertId", Long.toString(this.targetAlertId))
				.header("Authorization", "Bearer " + admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.activeSearchers").value(1))
			.andExpect(jsonPath("$.unhandledReports").value(2));

		// Q3=A: UNHANDLED -> HIDDEN -> UNHANDLED -> FORWARDED 양방향 되돌리기
		this.mockMvc
			.perform(patch("/api/admin/reports/" + firstReportId + "/status")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"HIDDEN\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("HIDDEN"))
			.andExpect(jsonPath("$.handledBy").isNumber())
			.andExpect(jsonPath("$.handledAt").isNotEmpty())
			.andExpect(jsonPath("$.unhandledReports").value(1));

		// HIDDEN -> UNHANDLED 복원 시 handledBy/handledAt null 초기화 및 unhandledReports +1
		this.mockMvc
			.perform(patch("/api/admin/reports/" + firstReportId + "/status")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"UNHANDLED\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("UNHANDLED"))
			.andExpect(jsonPath("$.handledBy").doesNotExist())
			.andExpect(jsonPath("$.unhandledReports").value(2));

		// UNHANDLED -> FORWARDED
		this.mockMvc
			.perform(patch("/api/admin/reports/" + firstReportId + "/status")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"FORWARDED\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("FORWARDED"))
			.andExpect(jsonPath("$.unhandledReports").value(1));
	}

	private int reportCount(long alertId) {
		Integer count = this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reports WHERE alert_id = ?",
				Integer.class, alertId);
		return (count == null) ? 0 : count;
	}

	private String demoToken(String role, int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

}
