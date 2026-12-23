package com.ondongne.search.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-3 통합: 중복 배치 재전송 멱등성, 지연 역순 도착 재평가 일치, 오차·단절·속도 필터 및 Cache-Control: no-store를
 * 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-3 경로 묶음 저장·중복 멱등성·지연 재평가 통합")
class SearchTrackConsistencyTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	JdbcTemplate jdbcTemplate;

	private long activeSeedAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		this.activeSeedAlertId = active.get(0).getId();
	}

	@Test
	@DisplayName("동일 clientSeq 재전송은 중복 저장 0건이고, 지연 역순 배치는 정순 전송과 동일한 거리·구간을 만든다")
	void deduplicatesRetriesAndMatchesOutOfOrderDistance() throws Exception {
		String citizen1 = demoCitizenToken(1);
		String citizen2 = demoCitizenToken(2);

		// 1) 정순 전송 (시민 1): t0(1), t0+10s(2), t0+20s(3)
		long s1 = startSession(citizen1);
		String chronoPayload = """
				{
				  "points": [
				    { "clientSeq": 1, "lat": 37.500000, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T14:20:00+09:00" },
				    { "clientSeq": 2, "lat": 37.500400, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:20:10+09:00" },
				    { "clientSeq": 3, "lat": 37.500800, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:20:20+09:00" },
				    { "clientSeq": 4, "lat": 37.502000, "lng": 127.036000, "accuracyM": 75.0, "recordedAt": "2026-12-21T14:20:25+09:00" },
				    { "clientSeq": 5, "lat": 37.520000, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:21:20+09:00" }
				  ]
				}
				""";
		MvcResult res1 = this.mockMvc
			.perform(post("/api/searches/" + s1 + "/tracks").header("Authorization", "Bearer " + citizen1)
				.contentType(MediaType.APPLICATION_JSON)
				.content(chronoPayload))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.batch.receivedCount").value(5))
			.andExpect(jsonPath("$.batch.acceptedCount").value(4))
			.andExpect(jsonPath("$.batch.duplicateCount").value(0))
			.andExpect(jsonPath("$.batch.rejectedAccuracyCount").value(1))
			.andExpect(jsonPath("$.segments.length()").value(2))
			.andReturn();
		JsonNode node1 = this.jsonMapper.readTree(res1.getResponse().getContentAsString());

		// 같은 배치 재전송: 중복 5건 처리 및 누적치 불변
		this.mockMvc
			.perform(post("/api/searches/" + s1 + "/tracks").header("Authorization", "Bearer " + citizen1)
				.contentType(MediaType.APPLICATION_JSON)
				.content(chronoPayload))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.batch.receivedCount").value(5))
			.andExpect(jsonPath("$.batch.acceptedCount").value(0))
			.andExpect(jsonPath("$.batch.duplicateCount").value(5))
			.andExpect(jsonPath("$.distanceM").value(node1.get("distanceM").asInt()))
			.andExpect(jsonPath("$.validPointCount").value(4));

		// 2) 지연 역순 도착 (시민 2): t0(1), t0+20s(2), t0+80s(3) 먼저 도착 후 t0+10s(4) 뒤늦게 도착
		long s2 = startSession(citizen2);
		this.mockMvc
			.perform(post("/api/searches/" + s2 + "/tracks").header("Authorization", "Bearer " + citizen2)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 1, "lat": 37.500000, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T14:20:00+09:00" },
						    { "clientSeq": 2, "lat": 37.500800, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:20:20+09:00" },
						    { "clientSeq": 3, "lat": 37.520000, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:21:20+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isOk());

		MvcResult res2 = this.mockMvc
			.perform(post("/api/searches/" + s2 + "/tracks").header("Authorization", "Bearer " + citizen2)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 4, "lat": 37.500400, "lng": 127.036000, "accuracyM": 12.0, "recordedAt": "2026-12-21T14:20:10+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode node2 = this.jsonMapper.readTree(res2.getResponse().getContentAsString());

		assertThat(node2.get("distanceM").asInt()).isEqualTo(node1.get("distanceM").asInt());
		assertThat(node2.get("validPointCount").asInt()).isEqualTo(node1.get("validPointCount").asInt());
		assertThat(node2.get("segments")).isEqualTo(node1.get("segments"));

		this.mockMvc.perform(get("/api/searches/" + s2).header("Authorization", "Bearer " + citizen2))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.lastClientSeq").value(4))
			.andExpect(jsonPath("$.distanceM").value(node1.get("distanceM").asInt()));
	}

	@Test
	@DisplayName("늦게 온 점이 60초 공백을 메우면 두 구간이 하나로 합쳐지고 저장된 구간 번호도 다시 쓴다")
	void lateGapFillerMergesSegmentsAndRewritesStoredVerdicts() throws Exception {
		String citizen = demoCitizenToken(1);
		long sid = startSession(citizen);

		// t0 → t0+70s: 60초 이상 공백이라 구간 2개, 거리 0
		JsonNode first = sendPoints(sid, citizen, point(1, 37.500000, "14:20:00") + "," + point(2, 37.500800, "14:21:10"));
		assertThat(first.get("segments")).hasSize(2);
		assertThat(first.get("distanceM").asInt()).isZero();
		assertThat(first.get("validPointCount").asInt()).isEqualTo(2);
		assertThat(storedVerdicts(sid)).containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:ACCEPTED:2"));

		// t0+35s 점이 늦게 도착: 35초 간격 두 번으로 이어져 구간 1개, 44.48m × 2
		JsonNode merged = sendPoints(sid, citizen, point(3, 37.500400, "14:20:35"));
		assertThat(merged.get("segments")).hasSize(1);
		assertThat(merged.get("distanceM").asInt()).isEqualTo(89);
		assertThat(merged.get("validPointCount").asInt()).isEqualTo(3);
		assertThat(storedVerdicts(sid))
			.containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:ACCEPTED:1", "3:ACCEPTED:1"));
	}

	@Test
	@DisplayName("늦게 온 점 때문에 뒤의 점이 15m/s를 넘게 되면 이미 받아들였던 그 점을 속도 초과로 바꾼다")
	void latePointTurnsLaterAcceptedPointIntoSpeedReject() throws Exception {
		String citizen = demoCitizenToken(1);
		long sid = startSession(citizen);

		// t0 → t0+30s 333.6m(11.1m/s): 받아들임
		JsonNode first = sendPoints(sid, citizen, point(1, 37.500000, "14:20:00") + "," + point(2, 37.503000, "14:20:30"));
		assertThat(first.get("distanceM").asInt()).isEqualTo(334);
		assertThat(first.get("validPointCount").asInt()).isEqualTo(2);
		assertThat(storedVerdicts(sid)).containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:ACCEPTED:1"));

		// t0+28s 점이 늦게 도착: 그 뒤 2초에 322.5m(161m/s)가 되어 seq 2는 제외
		JsonNode reordered = sendPoints(sid, citizen, point(3, 37.500100, "14:20:28"));
		assertThat(reordered.get("distanceM").asInt()).isEqualTo(11);
		assertThat(reordered.get("validPointCount").asInt()).isEqualTo(2);
		assertThat(storedVerdicts(sid))
			.containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:REJECTED_SPEED:-", "3:ACCEPTED:1"));
	}

	@Test
	@DisplayName("같은 시각이면 clientSeq 순으로 판정하고, 같은 시각 같은 좌표는 0m로 받아들인다")
	void sameTimestampOrdersByClientSeqAndAcceptsStationaryPoint() throws Exception {
		String citizen = demoCitizenToken(1);
		long sid = startSession(citizen);

		// seq 2가 먼저 도착하면 혼자라서 받아들임
		sendPoints(sid, citizen, point(2, 37.500400, "14:20:00"));
		assertThat(storedVerdicts(sid)).containsExactlyEntriesOf(verdicts("2:ACCEPTED:1"));

		// 같은 시각 seq 1이 늦게 도착: seq 1이 앞이 되고 seq 2는 Δt 0인데 좌표가 달라 제외
		JsonNode reordered = sendPoints(sid, citizen, point(1, 37.500000, "14:20:00"));
		assertThat(reordered.get("validPointCount").asInt()).isEqualTo(1);
		assertThat(reordered.get("distanceM").asInt()).isZero();
		assertThat(storedVerdicts(sid))
			.containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:REJECTED_SPEED:-"));

		// 같은 시각 seq 1과 같은 좌표: Δt 0이어도 이동이 없으니 받아들이고 거리는 그대로
		JsonNode stationary = sendPoints(sid, citizen, point(3, 37.500000, "14:20:00"));
		assertThat(stationary.get("validPointCount").asInt()).isEqualTo(2);
		assertThat(stationary.get("distanceM").asInt()).isZero();
		assertThat(stationary.get("segments")).hasSize(1);
		assertThat(stationary.get("segments").get(0)).hasSize(2);
		assertThat(storedVerdicts(sid))
			.containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:REJECTED_SPEED:-", "3:ACCEPTED:1"));
	}

	@Test
	@DisplayName("새 위치를 저장할 때 판정이 그대로인 점의 행은 다시 쓰지 않는다")
	void keepsRowsWhoseVerdictDidNotChange() throws Exception {
		String citizen = demoCitizenToken(1);
		long sid = startSession(citizen);
		sendPoints(sid, citizen, point(1, 37.500000, "14:20:00") + "," + point(2, 37.500100, "14:20:10"));
		List<String> before = rowVersions(sid);

		sendPoints(sid, citizen, point(3, 37.500200, "14:20:20"));

		assertThat(rowVersions(sid)).hasSize(3).startsWith(before.toArray(String[]::new));
		assertThat(storedVerdicts(sid))
			.containsExactlyEntriesOf(verdicts("1:ACCEPTED:1", "2:ACCEPTED:1", "3:ACCEPTED:1"));
	}

	/** 행을 고칠 때마다 바뀌는 PostgreSQL {@code xmin}을 clientSeq 순으로 읽는다. */
	private List<String> rowVersions(long sessionId) {
		return this.jdbcTemplate.queryForList(
				"SELECT xmin::text FROM track_points WHERE session_id = ? ORDER BY client_seq", String.class, sessionId);
	}

	private JsonNode sendPoints(long sessionId, String token, String pointsJson) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"points\":[" + pointsJson + "]}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString());
	}

	private static String point(int clientSeq, double lat, String kstTime) {
		return "{\"clientSeq\":" + clientSeq + ",\"lat\":" + lat + ",\"lng\":127.036000,\"accuracyM\":10.0,"
				+ "\"recordedAt\":\"2026-12-21T" + kstTime + "+09:00\"}";
	}

	/** DB에 저장된 점별 판정을 {@code clientSeq → "상태:구간"}으로 읽는다. 구간이 없으면 {@code -}. */
	private Map<Integer, String> storedVerdicts(long sessionId) {
		Map<Integer, String> stored = new LinkedHashMap<>();
		this.jdbcTemplate.query(
				"SELECT client_seq, filter_status, segment_no FROM track_points WHERE session_id = ? ORDER BY client_seq",
				(rs) -> {
					Object segment = rs.getObject("segment_no");
					stored.put(rs.getInt("client_seq"),
							rs.getString("filter_status") + ":" + ((segment == null) ? "-" : segment));
				}, sessionId);
		return stored;
	}

	private static Map<Integer, String> verdicts(String... entries) {
		Map<Integer, String> expected = new LinkedHashMap<>();
		for (String entry : entries) {
			int colon = entry.indexOf(':');
			expected.put(Integer.parseInt(entry.substring(0, colon)), entry.substring(colon + 1));
		}
		return expected;
	}

	private long startSession(String token) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/alerts/" + this.activeSeedAlertId + "/searches").header("Authorization",
					"Bearer " + token))
			.andExpect(status().isCreated())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("sessionId").asLong();
	}

	private String demoCitizenToken(int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode node = this.jsonMapper.readTree(res.getResponse().getContentAsString());
		return node.get("accessToken").asText();
	}

}
