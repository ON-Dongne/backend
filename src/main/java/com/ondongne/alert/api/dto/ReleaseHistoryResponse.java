package com.ondongne.alert.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.ReleasePurgeStep;
import com.ondongne.alert.release.AlertReleaseService.ReleaseView;
import com.ondongne.common.config.TimeConfig;

/**
 * 해제 이력 한 쪽 (005 contracts/admin-release.md 3장). 감사 이력이라 실명, 가린 이름, 좌표, 원문, 장소, 사진 경로, 파기 내역을
 * 두지 않는다(FR-019). {@code releasedBy}는 관리자 사용자 번호만 준다.
 */
public record ReleaseHistoryResponse(List<Item> items, int page, int size, long total) {

	public static ReleaseHistoryResponse of(List<ReleaseView> views, int page, int size, long total) {
		return new ReleaseHistoryResponse(views.stream().map(Item::of).toList(), page, size, total);
	}

	/** 해제 기록 한 건. */
	public record Item(long releaseId, long releaseGroupId, long alertId, String source,
			@JsonProperty("isTest") boolean isTest, long releasedBy, String reason, OffsetDateTime releasedAt,
			String purgeStatus, List<Step> steps, OffsetDateTime completedAt) {

		static Item of(ReleaseView view) {
			AlertRelease release = view.release();
			return new Item(release.getId(), release.getReleaseGroupId(), release.getAlertId(),
					release.getSource().name(), release.isTest(), release.getReleasedBy(), release.getReason().name(),
					TimeConfig.toKst(release.getReleasedAt()), release.getPurgeStatus().name(),
					view.steps().stream().map(Step::of).toList(), TimeConfig.toKst(release.getCompletedAt()));
		}

	}

	/**
	 * 도메인별 파기 결과. {@code lastError}는 예외의 짧은 클래스 이름뿐이다. {@code status}가 {@code DONE}인데
	 * {@code lastError}가 있으면 실패한 뒤 재시도로 끝난 도메인이다.
	 */
	public record Step(String domain, String status, int deletedCount, int attempts, OffsetDateTime lastAttemptAt,
			String lastError) {

		static Step of(ReleasePurgeStep step) {
			return new Step(step.getDomain().name(), step.getStatus().name(), step.getDeletedCount(),
					step.getAttempts(), TimeConfig.toKst(step.getLastAttemptAt()), step.getLastError());
		}

	}

}
