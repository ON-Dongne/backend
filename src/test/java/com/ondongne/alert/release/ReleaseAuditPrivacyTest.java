package com.ondongne.alert.release;

import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.infra.LocalPhotoStorage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T037 (T-8, US4, FR-018, FR-019, SC-007, research 8): 해제 한 건을 해제 완료까지 진행한 뒤 감사 이력 행, 이력 API 응답, 그동안의
 * 로그 출력에 가린 이름, 원문 일부, 장소 문자열, 좌표 문자열, 사진 파일 경로가 하나도 없다. 값은 모두 가상이다.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T-8 감사 이력과 로그의 금지 정보")
class ReleaseAuditPrivacyTest extends ReleaseTestSupport {

	private static final String NAME = "탐○○";

	private static final String RAW = "감사검사원문 빨간모자";

	private static final String REGION = "감사검사구";

	private static final String ADDR = "감사검사동 77-1";

	private static final String LAT_TEXT = "37.512345";

	private static final String LNG_TEXT = "127.054321";

	private static final String MEMO = "감사검사메모 파란우산";

	@Autowired
	ReleasePurgeRunner runner;

	@Autowired
	LocalPhotoStorage photoStorage;

	@Test
	@DisplayName("해제 완료까지 진행한 뒤 이력 행, 이력 API, 로그에 금지 정보가 0건이다")
	void auditTrailHasNoPersonalData(CapturedOutput output) throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R7201");
		this.jdbc.update("""
				UPDATE alerts SET raw_message = ?, region_name = ?, last_seen_addr = ?, last_seen_lat = ?,
				                  last_seen_lng = ?
				WHERE alert_id = ?
				""", "[가상] " + RAW, REGION, ADDR, Double.parseDouble(LAT_TEXT), Double.parseDouble(LNG_TEXT),
				alertId);
		String photoPath = this.photoStorage.store(alertId, new byte[] { 1, 2, 3 }, "jpg");
		this.jdbc.update("UPDATE missing_persons SET name_masked = ?, photo_path = ? WHERE alert_id = ?", NAME,
				photoPath, alertId);
		insertAppearance(alertId);
		insertActiveSearch(alertId);
		this.jdbc.update("""
				INSERT INTO reports (alert_id, reporter_id, lat, lng, seen_at, memo, created_at)
				VALUES (?, 1, ?, ?, now(), ?, now())
				""", alertId, Double.parseDouble(LAT_TEXT), Double.parseDouble(LNG_TEXT), MEMO);
		assertThat(this.photoStorage.find(photoPath)).isPresent();

		String admin = login("ADMIN");
		long releaseId = releaseOk(alertId, "FOUND", admin).get("releaseGroupId").asLong();
		// 확인 파기 시각 뒤로 진행해 해제 완료까지 간다
		OffsetDateTime verifyAfter = this.jdbc.queryForObject(
				"SELECT verify_after FROM alert_releases WHERE release_id = ?", OffsetDateTime.class, releaseId);
		assertThat(this.runner.runOnce(releaseId, verifyAfter.plusSeconds(1))).isEqualTo(PurgeStatus.COMPLETED);
		assertThat(this.photoStorage.find(photoPath)).isEmpty();

		String rows = String.join("\n", this.jdbc.queryForList(
				"SELECT row_to_json(r)::text FROM alert_releases r WHERE release_id = ?", String.class, releaseId))
				+ "\n" + String.join("\n", this.jdbc.queryForList(
						"SELECT row_to_json(s)::text FROM release_purge_steps s WHERE release_id = ?", String.class,
						releaseId));
		String history = this.mockMvc.perform(withToken(get("/api/admin/releases?size=100"), admin))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(rows).contains("\"COMPLETED\"");
		assertThat(history).contains("\"releaseId\":" + releaseId);

		// 로그를 실제로 잡고 있는지: 제보 파기 로그는 번호와 건수만 남긴다
		assertThat(output.getAll()).contains("report purge alertId=" + alertId);
		List<String> forbidden = List.of(NAME, RAW, "감사검사원문", MEMO, REGION, ADDR, LAT_TEXT, LNG_TEXT, photoPath,
				"photo.jpg");
		for (String text : forbidden) {
			assertThat(rows).as("감사 이력 행에 %s", text).doesNotContain(text);
			assertThat(history).as("이력 API 응답에 %s", text).doesNotContain(text);
			assertThat(output.getAll()).as("로그에 %s", text).doesNotContain(text);
		}
	}

}
