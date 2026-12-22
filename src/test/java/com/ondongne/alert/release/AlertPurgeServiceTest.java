package com.ondongne.alert.release;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.ondongne.alert.release.step.StepResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.FileSystemUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 005 T022: 경보 쪽 원자료 파기(research 4, FR-008, FR-009). 사진 파일, 실종자, 착의가 지워지고 경보 원자료 열이 비며 출처
 * 레코드 번호는 남는다. 다시 불러도 0건이다. 사진 삭제가 실패하면 예외이고 DB는 그대로다. 값은 모두 가상이다.
 */
class AlertPurgeServiceTest extends ReleaseTestSupport {

	@Autowired
	AlertPurgeService purgeService;

	@Value("${ondongne.upload-dir}")
	String uploadDir;

	private Path alertDir;

	@AfterEach
	void removeFiles() {
		if (this.alertDir != null) {
			FileSystemUtils.deleteRecursively(this.alertDir.toFile());
		}
	}

	@Test
	void purgesPhotoPersonAppearanceAndRawColumns() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T022-purge");
		Path photo = writePhoto(alertId);
		insertAppearance(alertId);
		markReleased(alertId);

		StepResult first = this.purgeService.purge(alertId);

		assertThat(first.deletedCount()).isEqualTo(3);
		assertThat(first.detail()).isEqualTo("photos=1,persons=1,appearances=1");
		assertThat(photo).doesNotExist();
		assertThat(countPersons(alertId)).isZero();
		Map<String, Object> row = this.jdbc.queryForMap("""
				SELECT raw_message, last_seen_addr, last_seen_lat, last_seen_lng, region_name, coord_precision, msg_sn,
				       status
				FROM alerts WHERE alert_id = ?
				""", alertId);
		assertThat(row.get("raw_message")).isNull();
		assertThat(row.get("last_seen_addr")).isNull();
		assertThat(row.get("last_seen_lat")).isNull();
		assertThat(row.get("last_seen_lng")).isNull();
		assertThat(row.get("region_name")).isNull();
		assertThat(row.get("coord_precision")).isEqualTo("NONE");
		// 003 수집이 같은 경보를 되살리지 않도록 출처 레코드 번호는 남긴다(FR-009, FR-016)
		assertThat(row.get("msg_sn")).isEqualTo("T022-purge");
		assertThat(row.get("status")).isEqualTo("RELEASED");

		StepResult again = this.purgeService.purge(alertId);
		assertThat(again.deletedCount()).isZero();
		assertThat(again.detail()).isEqualTo("photos=0,persons=0,appearances=0");
	}

	@Test
	void missingPhotoFileCountsAsDeleted() {
		long alertId = insertPublicAlert("DISASTER_SMS", "T022-nofile");
		this.jdbc.update("UPDATE missing_persons SET photo_path = ? WHERE alert_id = ?",
				"alerts/" + alertId + "/photo.jpg", alertId);
		markReleased(alertId);

		StepResult result = this.purgeService.purge(alertId);

		assertThat(result.detail()).isEqualTo("photos=0,persons=1,appearances=0");
		assertThat(countPersons(alertId)).isZero();
	}

	@Test
	void photoDeleteFailureThrowsAndKeepsDatabase() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T022-fail");
		// 사진 자리에 비어 있지 않은 폴더를 두면 삭제가 실패한다
		String relative = "alerts/" + alertId + "/photo.jpg";
		Path blocker = upload().resolve(relative);
		this.alertDir = blocker.getParent();
		Files.createDirectories(blocker);
		Files.write(blocker.resolve("keep"), new byte[] { 1 });
		this.jdbc.update("UPDATE missing_persons SET photo_path = ? WHERE alert_id = ?", relative, alertId);
		markReleased(alertId);

		assertThatThrownBy(() -> this.purgeService.purge(alertId)).isInstanceOf(UncheckedIOException.class);

		assertThat(countPersons(alertId)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("SELECT raw_message FROM alerts WHERE alert_id = ?", String.class,
				alertId))
			.isNotNull();
	}

	@Test
	void activeAlertIsNotPurged() {
		long alertId = insertPublicAlert("DISASTER_SMS", "T022-active");

		assertThatThrownBy(() -> this.purgeService.purge(alertId)).isInstanceOf(IllegalStateException.class);

		assertThat(countPersons(alertId)).isEqualTo(1);
	}

	private Path writePhoto(long alertId) throws Exception {
		String relative = "alerts/" + alertId + "/photo.jpg";
		Path photo = upload().resolve(relative);
		this.alertDir = photo.getParent();
		Files.createDirectories(photo.getParent());
		// JPEG 머리 바이트만 있는 가상 파일
		Files.write(photo, new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0 });
		this.jdbc.update("UPDATE missing_persons SET photo_path = ? WHERE alert_id = ?", relative, alertId);
		return photo;
	}

	private Path upload() {
		return Path.of(this.uploadDir).toAbsolutePath().normalize();
	}

	private void markReleased(long alertId) {
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE alert_id = ?", alertId);
	}

}
