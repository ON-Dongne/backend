package com.ondongne.search.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 주변 길 조회 (008 contracts/roads-api.md 1장). 모두 로그인 없이 부른다.
 */
@AutoConfigureMockMvc
@DisplayName("주변 길 조회 GET /api/alerts/{alertId}/roads")
class RoadControllerIntegrationTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	RoadStore roads;

	private long alertId;

	@BeforeEach
	void setUp() {
		this.alertId = this.alertRepository
			.saveAndFlush(Alert.issueTest(false, "서울특별시 강남구 역삼동", "가상 장소", new BigDecimal("37.500600"),
					new BigDecimal("127.036400"), "[실종경보] 주변 길 시험 경보", OffsetDateTime.now(TimeConfig.KST), null))
			.getId();
	}

	@AfterEach
	void tearDown() {
		this.alertRepository.deleteById(this.alertId);
	}

	@Test
	@DisplayName("정확한 목격 지점이 있으면 500m 안의 골목과 큰길을 주고 잇기만 하는 길은 빼며 저장하지 않게 한다")
	void returnsRoadsAroundTheLastSeenPoint() throws Exception {
		String raw = this.mockMvc.perform(get("/api/alerts/" + this.alertId + "/roads"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andReturn()
			.getResponse()
			.getContentAsString();
		JsonNode body = this.jsonMapper.readTree(raw);
		assertThat(body.propertyNames()).containsExactlyInAnyOrder("alertId", "status", "roadVersion", "pieces",
				"attribution");
		assertThat(body.get("status").asString()).isEqualTo("READY");
		assertThat(body.get("roadVersion").asString()).isEqualTo("20261223-1");
		assertThat(body.get("attribution").get("text").asString()).isEqualTo("© OpenStreetMap contributors");
		assertThat(body.get("attribution").get("url").asString())
			.isEqualTo("https://www.openstreetmap.org/copyright");

		Map<String, RoadPiece> stored = this.roads.findNear(37.5006, 127.0364, 520)
			.stream()
			.collect(Collectors.toMap(RoadPiece::id, Function.identity()));
		assertThat(body.get("pieces").size()).isGreaterThan(800);
		for (JsonNode piece : body.get("pieces")) {
			RoadPiece original = stored.get(piece.get("id").asString());
			assertThat(piece.propertyNames()).containsExactlyInAnyOrder("id", "kind", "path");
			assertThat(original.kind()).isNotEqualTo(Kind.LINK);
			assertThat(piece.get("kind").asString()).isEqualTo(original.kind().name());
			assertThat(piece.get("path").size()).isEqualTo(original.path().size());
		}
	}

	@Test
	@DisplayName("동네까지만 알거나 위치를 모르면 NO_EXACT_LOCATION이고 길은 비어 있다")
	void noExactLocation() throws Exception {
		this.jdbcTemplate.update("UPDATE alerts SET coord_precision = 'REGION' WHERE alert_id = ?", this.alertId);
		expectEmpty("NO_EXACT_LOCATION");

		this.jdbcTemplate.update(
				"UPDATE alerts SET coord_precision = 'NONE', last_seen_lat = NULL, last_seen_lng = NULL WHERE alert_id = ?",
				this.alertId);
		expectEmpty("NO_EXACT_LOCATION");
	}

	@Test
	@DisplayName("목격 지점의 길 자료가 없으면 NO_ROAD_DATA고 길은 비어 있다")
	void noRoadData() throws Exception {
		this.jdbcTemplate.update("UPDATE alerts SET last_seen_lat = 37.59 WHERE alert_id = ?", this.alertId);
		expectEmpty("NO_ROAD_DATA");
	}

	@Test
	@DisplayName("없는 경보, 검증 전 경보, 해제된 경보는 모두 404다")
	void hiddenAlertsAreNotFound() throws Exception {
		long pendingId = this.jdbcTemplate.queryForObject("""
				INSERT INTO alerts (source, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, safe182_id, visibility, coord_precision)
				VALUES ('SAFE182', 'ACTIVE', '가상구', '가상공원', 37.5006, 127.0364, '가상 원문', now(), '960101',
				        'PENDING_REVIEW', 'EXACT')
				RETURNING alert_id
				""", Long.class);
		expectNotFound(pendingId);
		this.alertRepository.deleteById(pendingId);

		Alert alert = this.alertRepository.findById(this.alertId).orElseThrow();
		alert.release(OffsetDateTime.now(TimeConfig.KST));
		this.alertRepository.saveAndFlush(alert);
		expectNotFound(this.alertId);

		expectNotFound(999_999_999L);
	}

	private void expectEmpty(String expectedStatus) throws Exception {
		this.mockMvc.perform(get("/api/alerts/" + this.alertId + "/roads"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value(expectedStatus))
			.andExpect(jsonPath("$.pieces").isEmpty());
	}

	private void expectNotFound(long id) throws Exception {
		this.mockMvc.perform(get("/api/alerts/" + id + "/roads"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));
	}

}
