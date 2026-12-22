package com.ondongne.alert.application;

import java.sql.Timestamp;
import java.time.Instant;

import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-9: 시민 요청 판정(contracts/alerts-delta.md 3절). visibility마다 {@code isActive}, {@code isCitizenVisible},
 * {@code isJoinable}이 표대로 나오고, 검증 전({@code PENDING_REVIEW}) 경보의 상세·사진은 없는 번호와 같은 404다
 * (FR-005a, FR-018a). 원문·이름·좌표는 가상 값이고, 넣은 행은 테스트가 끝나면 되돌린다.
 */
@AutoConfigureMockMvc
@Transactional
@DisplayName("T-9 시민 요청 판정")
class CitizenVisibilityRuleTest extends PostgresTestBase {

	private static final long MISSING_ID = 999_999_999L;

	@Autowired
	AlertQueryService alertQueryService;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	LocalPhotoStorage photoStorage;

	private long publicId;

	private long pendingId;

	private long hiddenMissingId;

	private long hiddenExpiredId;

	private long releasedId;

	@BeforeEach
	void insertAlerts() {
		this.publicId = insertCollected("PUBLIC", false, "900101");
		this.pendingId = insertCollected("PENDING_REVIEW", false, "900102");
		this.hiddenMissingId = insertCollected("HIDDEN_MISSING", false, "900103");
		this.hiddenExpiredId = insertCollected("HIDDEN_EXPIRED", false, "900104");
		this.releasedId = insertCollected("PUBLIC", true, "900105");
	}

	@Test
	@DisplayName("판정 메서드 세 개가 visibility별 표와 같다")
	void judgementsFollowContractTable() {
		expect(this.publicId, true, true, true);
		expect(this.hiddenMissingId, true, true, false);
		expect(this.hiddenExpiredId, true, true, false);
		expect(this.pendingId, true, false, false);
		expect(this.releasedId, false, false, false);
		expect(MISSING_ID, false, false, false);
	}

	@Test
	@DisplayName("검증 전 경보의 상세는 없는 번호와 같은 404 본문이다")
	void pendingDetailLooksLikeMissingAlert() throws Exception {
		String missing = notFoundBody(detail(MISSING_ID));
		assertThat(notFoundBody(detail(this.pendingId))).isEqualTo(missing);
	}

	@Test
	@DisplayName("검증 전 경보의 사진은 파일이 있어도 404이고, 같은 방식의 공개 경보 사진은 나온다")
	void pendingPhotoIsNotFound() throws Exception {
		this.mockMvc.perform(get("/api/alerts/{alertId}/photo", this.publicId)).andExpect(status().isOk());

		String missing = notFoundBody(photo(MISSING_ID));
		assertThat(notFoundBody(photo(this.pendingId))).isEqualTo(missing);
	}

	@Test
	@DisplayName("숨긴 경보의 상세는 보이고, 목록에는 공개 경보만 있다")
	void hiddenDetailVisibleButListPublicOnly() throws Exception {
		detail(this.hiddenMissingId).andExpect(status().isOk());
		detail(this.hiddenExpiredId).andExpect(status().isOk());

		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", hasItem((int) this.publicId)))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.pendingId))))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.hiddenMissingId))))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.hiddenExpiredId))));
	}

	@Test
	@DisplayName("001 방식으로 넣은 TEST 경보는 마이그레이션 뒤에도 공개·정확 좌표로 목록과 상세에 그대로 나온다")
	void legacyTestAlertStaysPublic() throws Exception {
		long legacyId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, status, last_seen_addr, last_seen_lat, last_seen_lng, raw_message, issued_at)
				VALUES ('TEST', 'ACTIVE', '가상공원 정문', 37.566000, 126.978000, '가상 경보 원문', now())
				RETURNING alert_id
				""", Long.class);

		expect(legacyId, true, true, true);
		this.mockMvc.perform(get("/api/alerts?lat=37.566&lng=126.978&radiusKm=1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[?(@.alertId == %d)].sources[0]".formatted(legacyId)).value("TEST"))
			.andExpect(jsonPath("$[?(@.alertId == %d)].coordPrecision".formatted(legacyId)).value("EXACT"));
		detail(legacyId).andExpect(status().isOk())
			.andExpect(jsonPath("$.joinable").value(true))
			.andExpect(jsonPath("$.sourceLabel").value("TEST · 모의 발령"));
	}

	private void expect(long alertId, boolean active, boolean citizenVisible, boolean joinable) {
		assertThat(this.alertQueryService.isActive(alertId)).as("isActive(%d)", alertId).isEqualTo(active);
		assertThat(this.alertQueryService.isCitizenVisible(alertId)).as("isCitizenVisible(%d)", alertId)
			.isEqualTo(citizenVisible);
		assertThat(this.alertQueryService.isJoinable(alertId)).as("isJoinable(%d)", alertId).isEqualTo(joinable);
	}

	private ResultActions detail(long alertId) throws Exception {
		return this.mockMvc.perform(get("/api/alerts/{alertId}", alertId));
	}

	private ResultActions photo(long alertId) throws Exception {
		return this.mockMvc.perform(get("/api/alerts/{alertId}/photo", alertId));
	}

	private static String notFoundBody(ResultActions result) throws Exception {
		return result.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"))
			.andReturn()
			.getResponse()
			.getContentAsString();
	}

	/** 안전Dream 수집 경보 한 건과 사진 있는 실종자 행을 넣는다. */
	private long insertCollected(String visibility, boolean released, String safe182Id) {
		Timestamp now = Timestamp.from(Instant.now());
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, released_at, safe182_id, visibility, coord_precision)
				VALUES ('SAFE182', ?, '가상구', '가상공원 정문', 37.566000, 126.978000, '가상 실종경보 원문', ?, ?, ?, ?,
				        'EXACT')
				RETURNING alert_id
				""", Long.class, released ? "RELEASED" : "ACTIVE", now, released ? now : null, safe182Id,
				visibility);
		String photoPath = this.photoStorage.store(alertId, new byte[] { 1 }, "png");
		this.jdbc.update("""
				INSERT INTO missing_persons (alert_id, missing_at, name_masked, gender, age, photo_path)
				VALUES (?, ?, '가○○', 'M', 79, ?)
				""", alertId, now, photoPath);
		return alertId;
	}

}
