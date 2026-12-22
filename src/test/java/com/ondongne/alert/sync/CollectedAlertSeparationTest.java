package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.ondongne.alert.domain.AppearanceValidator;
import com.ondongne.alert.domain.ExtractedAppearance;
import com.ondongne.alert.domain.Gender;
import com.ondongne.alert.domain.ValidatedPerson;

import com.ondongne.alert.sync.infra.DisasterSmsClient;
import com.ondongne.alert.sync.infra.Safe182Client;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-6: 수집 경보와 TEST 경보 분리, 출처 검증에 따른 시민 공개, 문자 가려내기(FR-003), 안전Dream 등록 범위(FR-002a). 공공
 * API는 부르지 않고 가짜 서버가 고정 응답을 돌려준다. 이름·원문·주소는 모두 가상 값이다. 수집은 건마다 따로 트랜잭션을 열기
 * 때문에 이 테스트는 트랜잭션으로 되돌리지 않고, 끝나면 넣은 행과 출처 상태를 직접 되돌린다.
 */
@AutoConfigureMockMvc
@DisplayName("T-6 수집 경보 분리와 등록 범위")
class CollectedAlertSeparationTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	MissingAlertFilter filter;

	@Autowired
	CollectedAlertUpserter upserter;

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	AppearanceValidator validator;

	@Autowired
	FakeAppearanceExtractor extractor;

	private AlertCleanup cleanup;

	private long lastCallId;

	/** 오늘 정오(KST). 자정 근처에 돌아도 요청 수가 바뀌지 않게 고정한다. */
	private Clock clock;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
	}

	@AfterEach
	void restore() {
		this.extractor.reset();
		this.jdbc.update("DELETE FROM appearances WHERE person_id IN (SELECT person_id FROM missing_persons p "
				+ "JOIN alerts a USING (alert_id) WHERE a.source <> 'TEST')");
		this.cleanup.restore();
		this.jdbc.update("DELETE FROM sync_calls WHERE call_id > ?", this.lastCallId);
		this.jdbc.update("""
				UPDATE source_states SET verified = FALSE, verified_at = NULL, verified_by = NULL,
				       unverified_reason = 'NO_DATA_YET', last_call_at = NULL, last_result = NULL,
				       last_success_at = NULL, consecutive_failures = 0
				""");
	}

	@Test
	@DisplayName("미검증 출처의 문자 경보는 검증 전으로 등록되고 시민 목록·상세에 없다")
	void unverifiedSourceStaysOffCitizenScreens() throws Exception {
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());

		disasterSmsCollector(sources).collect();

		Map<String, Object> row = collected("DISASTER_SMS", "900001");
		assertThat(row.get("visibility")).isEqualTo("PENDING_REVIEW");
		assertThat(row.get("is_seed")).isEqualTo(false);
		long alertId = ((Number) row.get("alert_id")).longValue();
		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) alertId))));
		this.mockMvc.perform(get("/api/alerts/" + alertId)).andExpect(status().isNotFound());
		sources.verify();
	}

	@Test
	@DisplayName("검증된 출처의 문자 경보는 시민 상세에 출처와 함께 나오고 TEST가 아니다")
	void verifiedSourceShowsOnCitizenScreens() throws Exception {
		markVerified("DISASTER_SMS");
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());

		disasterSmsCollector(sources).collect();

		long alertId = ((Number) collected("DISASTER_SMS", "900001").get("alert_id")).longValue();
		this.mockMvc.perform(get("/api/alerts/" + alertId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.source").value("DISASTER_SMS"))
			.andExpect(jsonPath("$.isTest").value(false))
			.andExpect(jsonPath("$.sources[0]").value("DISASTER_SMS"))
			.andExpect(jsonPath("$.regionName").value("서울특별시 가상구"));
		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(jsonPath("$[*].alertId", hasItem((int) alertId)));
		// 실종경보가 아닌 한파 문자는 등록하지 않는다
		assertThat(countCollected("DISASTER_SMS", "900002")).isZero();
	}

	@Test
	@DisplayName("수집은 TEST 경보를 만들거나 고치지 않는다")
	void collectionNeverTouchesTestAlerts() {
		List<Map<String, Object>> before = testAlerts();
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());
		respondJson(sources.safe182(), safe182(LocalDate.now(this.clock)));

		disasterSmsCollector(sources).collect();
		safe182Collector(sources).collect();

		assertThat(testAlerts()).isEqualTo(before);
		assertThat(this.jdbc.queryForObject(
				"SELECT count(*) FROM alerts WHERE source = 'TEST' AND (msg_sn IS NOT NULL OR safe182_id IS NOT NULL)",
				Integer.class))
			.isZero();
	}

	@Test
	@DisplayName("같은 문자를 다시 받아도 경보는 하나다")
	void sameMessageTwiceKeepsOneAlert() {
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());
		respondJson(sources.disasterSms(), todaySms());
		DisasterSmsCollector collector = disasterSmsCollector(sources);

		collector.collect();
		collector.collect();

		assertThat(countCollected("DISASTER_SMS", "900001")).isEqualTo(1);
	}

	@Test
	@DisplayName("안전Dream은 발생 7일 이내만 새로 등록하고 실명은 가려 저장한다")
	void safe182RegistersOnlyRecentCases() {
		MockSources sources = mockSources();
		LocalDate today = LocalDate.now(this.clock);
		respondJson(sources.safe182(), safe182(today, today.minusDays(8)));

		safe182Collector(sources).collect();

		Map<String, Object> recent = collected("SAFE182", "9000001");
		assertThat(recent.get("visibility")).isEqualTo("PENDING_REVIEW");
		assertThat(countCollected("SAFE182", "9000002")).isZero();
		Map<String, Object> person = this.jdbc.queryForMap(
				"SELECT name_masked, gender, age FROM missing_persons WHERE alert_id = ?", recent.get("alert_id"));
		assertThat(person.get("name_masked")).isEqualTo("가○○");
		assertThat(person.get("gender")).isEqualTo("M");
		assertThat(((Number) person.get("age")).intValue()).isEqualTo(79);
		assertThat((String) this.jdbc.queryForObject("SELECT raw_message FROM alerts WHERE alert_id = ?", String.class,
				recent.get("alert_id")))
			.doesNotContain("가나다");
	}

	@Test
	@DisplayName("문자 가려내기: 실종+동반 낱말, 찾습니다+나이만 고른다")
	void filterPicksOnlyMissingAlerts() {
		assertThat(this.filter.isMissingAlert("배회 중인 가○○씨(남, 79세)를 찾습니다. 실종 신고 112")).isTrue();
		assertThat(this.filter.isMissingAlert("가○○ 씨 실종, 목격하신 분은 112로 연락 바랍니다")).isTrue();
		assertThat(this.filter.isMissingAlert("[가상경찰서] 가○○(여, 8세)를 찾습니다. 분홍 점퍼")).isTrue();
		assertThat(this.filter.isMissingAlert("오늘 오후 한파가 예상되니 외출을 자제해 주세요")).isFalse();
		assertThat(this.filter.isMissingAlert("어르신 실종 예방 교육을 주민센터에서 엽니다")).isFalse();
		assertThat(this.filter.isMissingAlert("잃어버린 물건을 찾습니다")).isFalse();
		assertThat(this.filter.isMissingAlert(null)).isFalse();
	}

	@Test
	@DisplayName("착의 추출의 장소·이름·성별·나이는 원문에 근거가 있을 때만 남는다")
	void personFieldsNeedEvidenceInRawMessage() {
		String raw = "[가상경찰서] 가○○씨(남, 79세)를 찾습니다. 가상공원 정문 부근에서 마지막으로 보였습니다.";

		ValidatedPerson kept = this.validator.validatePerson(raw,
				new ExtractedAppearance(null, null, null, null, null, null, "가상공원 정문", "가○○", "M", 79));
		assertThat(kept.lastSeenPlace()).isEqualTo("가상공원 정문");
		assertThat(kept.nameMasked()).isEqualTo("가○○");
		assertThat(kept.gender()).isEqualTo(Gender.M);
		assertThat(kept.age()).isEqualTo(79);
		assertThat(kept.rejectedFields()).isEmpty();

		ValidatedPerson dropped = this.validator.validatePerson(raw,
				new ExtractedAppearance(null, null, null, null, null, null, "가상역 2번 출구", "나○○", "F", 80));
		assertThat(dropped.lastSeenPlace()).isNull();
		assertThat(dropped.nameMasked()).isNull();
		assertThat(dropped.gender()).isNull();
		assertThat(dropped.age()).isNull();
		assertThat(dropped.rejectedFields()).containsExactly("lastSeenPlace", "nameMasked", "gender", "age");
	}

	@Test
	@DisplayName("문자 경보는 대조를 통과한 이름·성별·나이·장소를 채우고, 걸러진 항목은 미상이다")
	void disasterSmsFillsPersonFromExtraction() {
		this.extractor.behave((raw) -> Optional.of(new ExtractedAppearance(165, null, "회색 점퍼", "검정 바지", "흰색 운동화",
				null, "가상공원 정문 부근", "가○○", "M", 81)));
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());

		disasterSmsCollector(sources).collect();

		Object alertId = collected("DISASTER_SMS", "900001").get("alert_id");
		await().atMost(Duration.ofSeconds(5))
			.until(() -> !"PENDING".equals(this.jdbc.queryForObject("""
					SELECT ap.extract_status FROM appearances ap JOIN missing_persons p USING (person_id)
					WHERE p.alert_id = ?""", String.class, alertId)));
		Map<String, Object> person = this.jdbc.queryForMap(
				"SELECT name_masked, gender, age, missing_at FROM missing_persons WHERE alert_id = ?", alertId);
		assertThat(person.get("name_masked")).isEqualTo("가○○");
		assertThat(person.get("gender")).isEqualTo("M");
		// 원문은 79세라 81은 근거가 없다
		assertThat(person.get("age")).isNull();
		assertThat(person.get("missing_at")).isNull();
		assertThat(this.jdbc.queryForObject("SELECT last_seen_addr FROM alerts WHERE alert_id = ?", String.class,
				alertId))
			.isEqualTo("가상공원 정문 부근");
		assertThat(this.jdbc.queryForObject("""
				SELECT ap.rejected_fields FROM appearances ap JOIN missing_persons p USING (person_id)
				WHERE p.alert_id = ?""", String.class, alertId)).contains("age");
	}

	@Test
	@DisplayName("실명 가리기: 세 글자는 김○○, 두 글자는 김○")
	void nameMaskerHidesGivenName() {
		assertThat(NameMasker.mask("김철수")).isEqualTo("김○○");
		assertThat(NameMasker.mask("김수")).isEqualTo("김○");
		assertThat(NameMasker.mask(" 남궁민수 ")).isEqualTo("남○○○");
		assertThat(NameMasker.mask("")).isNull();
		assertThat(NameMasker.mask(null)).isNull();
	}

	private DisasterSmsCollector disasterSmsCollector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		return new DisasterSmsCollector(
				new DisasterSmsClient(sources.clients(), properties, this.jsonMapper, this.clock), this.filter,
				this.upserter, this.recorder, this.sourceStateService, properties, this.clock);
	}

	private Safe182Collector safe182Collector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		return new Safe182Collector(new Safe182Client(sources.clients(), properties, this.jsonMapper, this.clock),
				this.upserter, this.recorder, this.sourceStateService, properties, this.clock);
	}

	private static SyncProperties keyedProperties() {
		SyncProperties properties = new SyncProperties();
		properties.getDisasterSms().setServiceKey("test-key");
		properties.getSafe182().setEsntlId("test-id");
		properties.getSafe182().setAuthKey("test-key");
		return properties;
	}

	private static void respondJson(MockRestServiceServer server, String json) {
		server.expect(anything()).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
	}

	/** 고정 문자 응답의 발송 날짜를 오늘로 바꾼다. */
	private String todaySms() {
		String today = LocalDate.now(this.clock).format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
		return fixture("disaster-sms-missing.json").replace("2026/12/22", today);
	}

	/** 발생일만 다른 가상 안전Dream 응답. 번호는 9000001부터 차례로 붙는다. */
	private String safe182(LocalDate... occurredOn) {
		StringBuilder list = new StringBuilder();
		for (int i = 0; i < occurredOn.length; i++) {
			if (i > 0) {
				list.append(',');
			}
			list.append("""
					{"rnum":%d,"occrde":"%s","alldressingDscd":"회색 점퍼, 검정 바지","ageNow":"79","age":79,
					 "writngTrgetDscd":"070","sexdstnDscd":"남자","etcSpfeatr":"키 165cm","occrAdres":"서울특별시 가상구 가상동",
					 "nm":"가나다","msspsnIdntfccd":%d,"tknphotolength":0,"tknphotoFile":""}
					""".formatted(i + 1, occurredOn[i].format(DateTimeFormatter.BASIC_ISO_DATE), 9000001 + i));
		}
		return """
				{"totalCount":%d,"list":[%s],"result":"00","msg":"OK"}
				""".formatted(occurredOn.length, list);
	}

	private void markVerified(String source) {
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL "
				+ "WHERE source = ?", source);
	}

	private Map<String, Object> collected(String source, String key) {
		return this.jdbc.queryForMap("""
				SELECT alert_id, visibility, is_seed FROM alerts
				WHERE source = ? AND coalesce(msg_sn, safe182_id) = ?
				""", source, key);
	}

	private int countCollected(String source, String key) {
		return this.jdbc.queryForObject(
				"SELECT count(*) FROM alerts WHERE source = ? AND coalesce(msg_sn, safe182_id) = ?", Integer.class,
				source, key);
	}

	private List<Map<String, Object>> testAlerts() {
		return this.jdbc.queryForList("""
				SELECT alert_id, status, visibility, raw_message, region_name, miss_count FROM alerts
				WHERE source = 'TEST' ORDER BY alert_id
				""");
	}

}
