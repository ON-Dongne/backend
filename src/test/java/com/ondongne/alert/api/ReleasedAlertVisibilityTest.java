package com.ondongne.alert.api;

import java.sql.Timestamp;
import java.time.Instant;

import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-2: 해제된 경보는 목록·상세·사진 어디에도 나오지 않는다(FR-019). 실종자 행이 남은 해제 건(해제 직후)과 없는 해제 건(파기
 * 뒤)을 모두 본다. 이름·원문·좌표는 가상 값이고, 넣은 행은 테스트가 끝나면 되돌린다.
 */
@AutoConfigureMockMvc
@Transactional
@DisplayName("T-2 해제된 경보 차단")
class ReleasedAlertVisibilityTest extends PostgresTestBase {

	private static final long MISSING_ID = 999_999_999L;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	LocalPhotoStorage photoStorage;

	private long activeId;

	private long releasedWithPersonId;

	private long releasedWithoutPersonId;

	@BeforeEach
	void insertAlerts() {
		this.activeId = insertAlert(false);
		insertPersonWithPhoto(this.activeId);
		this.releasedWithPersonId = insertAlert(true);
		insertPersonWithPhoto(this.releasedWithPersonId);
		this.releasedWithoutPersonId = insertAlert(true);
	}

	@Test
	@DisplayName("목록에는 진행 중 경보만 있고 해제된 경보는 없다")
	void listExcludesReleasedAlerts() throws Exception {
		for (String url : new String[] { "/api/alerts", "/api/alerts?lat=37.566&lng=126.978&radiusKm=5" }) {
			this.mockMvc.perform(get(url))
				.andExpect(status().isOk())
				.andExpect(noStore())
				.andExpect(jsonPath("$[*].alertId", hasItem((int) this.activeId)))
				.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.releasedWithPersonId))))
				.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.releasedWithoutPersonId))));
		}
	}

	@Test
	@DisplayName("해제된 경보와 없는 번호의 상세는 같은 404 본문이다")
	void detailOfReleasedAlertLooksLikeMissingAlert() throws Exception {
		detail(this.activeId).andExpect(status().isOk()).andExpect(noStore());

		String missing = notFoundBody(detail(MISSING_ID));
		assertThat(notFoundBody(detail(this.releasedWithPersonId))).isEqualTo(missing);
		assertThat(notFoundBody(detail(this.releasedWithoutPersonId))).isEqualTo(missing);
	}

	@Test
	@DisplayName("해제된 경보의 사진은 파일이 남아 있어도 404다")
	void photoOfReleasedAlertIsNotFound() throws Exception {
		// 진행 중이면 같은 방식으로 넣은 사진이 나온다. 아래 404가 파일이 없어서가 아님을 보인다
		photo(this.activeId).andExpect(status().isOk())
			.andExpect(content().contentType(MediaType.IMAGE_PNG))
			.andExpect(noStore());

		notFoundBody(photo(this.releasedWithPersonId));
		notFoundBody(photo(this.releasedWithoutPersonId));
	}

	private ResultActions detail(long alertId) throws Exception {
		return this.mockMvc.perform(get("/api/alerts/{alertId}", alertId));
	}

	private ResultActions photo(long alertId) throws Exception {
		return this.mockMvc.perform(get("/api/alerts/{alertId}/photo", alertId));
	}

	private static String notFoundBody(ResultActions result) throws Exception {
		return result.andExpect(status().isNotFound())
			.andExpect(noStore())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"))
			.andReturn()
			.getResponse()
			.getContentAsString();
	}

	private static ResultMatcher noStore() {
		return header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store"));
	}

	private long insertAlert(boolean released) {
		Timestamp now = Timestamp.from(Instant.now());
		return this.jdbc.queryForObject("""
				INSERT INTO alerts (source, status, last_seen_addr, last_seen_lat, last_seen_lng, raw_message,
				                    issued_at, released_at)
				VALUES ('TEST', ?, '가상공원 정문', 37.566000, 126.978000, '가상 경보 원문', ?, ?)
				RETURNING alert_id
				""", Long.class, released ? "RELEASED" : "ACTIVE", now, released ? now : null);
	}

	private void insertPersonWithPhoto(long alertId) {
		String photoPath = this.photoStorage.store(alertId, new byte[] { 1 }, "png");
		this.jdbc.update("""
				INSERT INTO missing_persons (alert_id, missing_at, name_masked, gender, age, photo_path)
				VALUES (?, ?, '가○○', 'M', 70, ?)
				""", alertId, Timestamp.from(Instant.now()), photoPath);
	}

}
