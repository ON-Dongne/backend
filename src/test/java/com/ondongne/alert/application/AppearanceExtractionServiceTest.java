package com.ondongne.alert.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;

import com.ondongne.alert.api.dto.MockAlertRequest;
import com.ondongne.alert.domain.ExtractedAppearance;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 발령 뒤 추출이 원문 대조를 거쳐 저장되고(FR-009), 실패해도 발령은 남으며(FR-010), 추출 중 해제되면 결과를 버리는지(FR-021)
 * 확인한다. 언어 모델은 가짜를 쓴다.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("모의 발령 뒤 착의 추출")
class AppearanceExtractionServiceTest extends PostgresTestBase {

	@Autowired
	MockAlertService mockAlertService;

	@Autowired
	FakeAppearanceExtractor extractor;

	@Autowired
	JdbcTemplate jdbc;

	private AlertCleanup cleanup;

	@BeforeEach
	void rememberAlerts() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
	}

	@AfterEach
	void resetExtractorAndAlerts() {
		this.extractor.reset();
		this.cleanup.restore();
	}

	@Test
	@DisplayName("근거 있는 값만 저장하고 원문에 없는 항목은 미상과 rejected_fields로 남긴다")
	void savesOnlyGroundedValues() {
		this.extractor
			.behave((raw) -> Optional.of(new ExtractedAppearance(170, "마른", "빨간 후드티", "청바지", "검정 운동화", null)));

		Map<String, Object> row = awaitFinished(issue());

		assertThat(row).containsEntry("extract_status", "SUCCESS")
			.containsEntry("top", "빨간 후드티")
			.containsEntry("top_color_key", "red")
			.containsEntry("body_type_level", "THIN")
			.containsEntry("bottom", null)
			.containsEntry("rejected_fields", "bottom")
			.containsEntry("model", "fake-model");
		assertThat(((Number) row.get("height_cm")).intValue()).isEqualTo(170);
		assertThat(row.get("extracted_at")).isNotNull();
	}

	@Test
	@DisplayName("추출이 실패하거나 예외가 나도 경보는 남고 착의만 FAILED다")
	void failureKeepsAlert() {
		this.extractor.behave((raw) -> Optional.empty());
		assertThat(awaitFinished(issue())).containsEntry("extract_status", "FAILED").containsEntry("top", null);

		this.extractor.behave((raw) -> {
			throw new IllegalStateException("fake");
		});
		assertThat(awaitFinished(issue())).containsEntry("extract_status", "FAILED")
			.containsEntry("status", "ACTIVE");
	}

	@Test
	@DisplayName("추출하는 동안 해제되면 결과를 저장하지 않는다")
	void discardsResultAfterRelease(CapturedOutput output) {
		CountDownLatch released = new CountDownLatch(1);
		this.extractor.behave((raw) -> {
			awaitQuietly(released);
			return Optional.of(FakeAppearanceExtractor.FIXED);
		});
		long alertId = issue();

		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE alert_id = ?", alertId);
		released.countDown();

		await().atMost(Duration.ofSeconds(5))
			.until(() -> output.getAll().contains("alertId=" + alertId + " status=skipped_released"));
		assertThat(row(alertId)).containsEntry("extract_status", "PENDING")
			.containsEntry("top", null)
			.containsEntry("model", null);
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private long issue() {
		MockAlertRequest request = new MockAlertRequest(new BigDecimal("37.566"), new BigDecimal("126.978"), "가상공원 정문",
				"가상 원문. 170cm, 마른 체형, 빨간 후드티, 검정 운동화", OffsetDateTime.now().minusHours(1), null);
		return this.mockAlertService.issue(request, null, 1L).getId();
	}

	private Map<String, Object> awaitFinished(long alertId) {
		await().atMost(Duration.ofSeconds(5)).until(() -> !"PENDING".equals(row(alertId).get("extract_status")));
		return row(alertId);
	}

	private Map<String, Object> row(long alertId) {
		return this.jdbc.queryForMap("""
				SELECT a.status, p.* FROM alerts a
				JOIN missing_persons m ON m.alert_id = a.alert_id
				JOIN appearances p ON p.person_id = m.person_id
				WHERE a.alert_id = ?
				""", alertId);
	}

}
