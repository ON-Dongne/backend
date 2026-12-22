package com.ondongne.alert.release;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.sql.Timestamp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Value;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-1 (US1): 해제 응답을 받은 직후 시민 조회가 막힌다(FR-007, SC-001). 005는 조회 경로를 고치지 않고 001~004의 기존 차단에
 * 기댄다(contracts/domain-calls.md 2장).
 */
@DisplayName("T-1 해제 직후 조회 차단")
class ReleaseBlocksReadsTest extends ReleaseTestSupport {

	@Value("${ondongne.upload-dir}")
	String uploadDir;

	private Path photo;

	@AfterEach
	void deletePhoto() throws Exception {
		if (this.photo != null) {
			Files.deleteIfExists(this.photo);
		}
	}

	@Test
	@DisplayName("해제 전에는 목록·상세·사진·밀집도·제보 피드가 보이고, 해제 직후 목록에서 빠지며 상세·사진·밀집도 404, 제보 피드는 비어 있다")
	void releaseBlocksReads() throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R1001");
		storePhoto(alertId);
		insertReport(alertId);
		String admin = login("ADMIN");

		this.mockMvc.perform(nearby()).andExpect(jsonPath("$[*].alertId", hasItem((int) alertId)));
		this.mockMvc.perform(get("/api/alerts/" + alertId)).andExpect(status().isOk());
		this.mockMvc.perform(get("/api/alerts/" + alertId + "/photo")).andExpect(status().isOk());
		this.mockMvc.perform(get("/api/alerts/" + alertId + "/density")).andExpect(status().isOk());
		this.mockMvc.perform(withToken(get("/api/admin/alerts/" + alertId + "/reports"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.reports.length()").value(1));

		releaseOk(alertId, "FOUND", admin);

		this.mockMvc.perform(nearby()).andExpect(jsonPath("$[*].alertId", not(hasItem((int) alertId))));
		this.mockMvc.perform(get("/api/alerts")).andExpect(jsonPath("$[*].alertId", not(hasItem((int) alertId))));
		this.mockMvc.perform(get("/api/alerts/" + alertId)).andExpect(status().isNotFound());
		this.mockMvc.perform(get("/api/alerts/" + alertId + "/photo")).andExpect(status().isNotFound());
		this.mockMvc.perform(get("/api/alerts/" + alertId + "/density")).andExpect(status().isNotFound());
		this.mockMvc.perform(withToken(get("/api/admin/alerts/" + alertId + "/reports"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.reports.length()").value(0));
	}

	private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder nearby() {
		return get("/api/alerts").param("lat", String.valueOf(LAT))
			.param("lng", String.valueOf(LNG))
			.param("radiusKm", "2");
	}

	private void storePhoto(long alertId) throws Exception {
		String relative = "alerts/" + alertId + "/photo.jpg";
		this.photo = Path.of(this.uploadDir).toAbsolutePath().normalize().resolve(relative);
		Files.createDirectories(this.photo.getParent());
		// JPEG 머리 바이트만 있는 가상 파일
		Files.write(this.photo, new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0 });
		this.jdbc.update("UPDATE missing_persons SET photo_path = ? WHERE alert_id = ?", relative, alertId);
	}

	private void insertReport(long alertId) {
		Timestamp now = Timestamp.from(Instant.now());
		this.jdbc.update("""
				INSERT INTO reports (alert_id, reporter_id, lat, lng, seen_at, memo, created_at)
				VALUES (?, 1, ?, ?, ?, '가상 목격 메모', ?)
				""", alertId, LAT, LNG, now, now);
	}

}
