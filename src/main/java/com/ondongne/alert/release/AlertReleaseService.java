package com.ondongne.alert.release;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.alert.domain.ReleasePurgeStep;
import com.ondongne.alert.domain.ReleaseReason;
import com.ondongne.alert.infra.AlertReleaseRepository;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.ReleasePurgeStepRepository;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 005 공식 해제 확정 (research 1, FR-005c, FR-006, FR-007). 대상 경보와 같은 사건의 진행 중 경보를 잠가 함께 해제하고, 경보마다
 * 해제 기록과 파기 단계 4개({@code PENDING})를 한 트랜잭션에서 만든다. 파기와 통지는 커밋 뒤 {@link ReleasePurgeRunner}가 한다.
 */
@Service
public class AlertReleaseService {

	private final AlertRepository alertRepository;

	private final AlertReleaseRepository releaseRepository;

	private final ReleasePurgeStepRepository stepRepository;

	private final ReleaseProperties properties;

	private final Clock clock;

	public AlertReleaseService(AlertRepository alertRepository, AlertReleaseRepository releaseRepository,
			ReleasePurgeStepRepository stepRepository, ReleaseProperties properties, Clock clock) {
		this.alertRepository = alertRepository;
		this.releaseRepository = releaseRepository;
		this.stepRepository = stepRepository;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * 경보를 해제한다. 이미 해제된 경보면 아무것도 만들지 않고 기존 묶음 번호를 돌려준다.
	 * @param alertId 요청받은 경보
	 * @param reason 해제 근거
	 * @param adminId 해제한 관리자 사용자 번호
	 * @throws BusinessException {@code ALERT_NOT_FOUND}: 경보가 없다
	 */
	@Transactional
	public ReleaseOutcome release(long alertId, ReleaseReason reason, long adminId) {
		Alert target = this.alertRepository.findByIdForUpdate(alertId)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
		if (target.getStatus() == AlertStatus.RELEASED) {
			// 001 시드처럼 해제 기록 없이 해제된 경보는 묶음이 없다. 새로 기록하지 않는다(contracts/admin-release.md 1장)
			Long groupId = this.releaseRepository.findByAlertId(alertId)
				.map(AlertRelease::getReleaseGroupId)
				.orElse(null);
			return new ReleaseOutcome(true, groupId, target.getReleasedAt());
		}

		List<Alert> targets = new ArrayList<>();
		targets.add(target);
		if (target.getIncidentId() != null) {
			for (Alert linked : this.alertRepository.findActiveByIncidentIdForUpdate(target.getIncidentId())) {
				if (!linked.getId().equals(target.getId())) {
					targets.add(linked);
				}
			}
		}

		OffsetDateTime now = OffsetDateTime.now(this.clock);
		long groupId = this.releaseRepository.nextReleaseId();
		for (Alert alert : targets) {
			long releaseId = (alert == target) ? groupId : this.releaseRepository.nextReleaseId();
			alert.release(now);
			this.releaseRepository.save(AlertRelease.open(releaseId, groupId, alert, adminId, reason,
					this.properties.getVerifyDelay()));
			for (PurgeDomain domain : PurgeDomain.values()) {
				this.stepRepository.save(ReleasePurgeStep.pending(releaseId, domain));
			}
		}
		return new ReleaseOutcome(false, groupId, now);
	}

	/**
	 * 묶음의 현재 상태. 요청받은 경보를 첫 원소로, 나머지는 해제 번호 순이다. 단계는 ALERT, SEARCH, DENSITY, REPORT 순이다.
	 */
	@Transactional(readOnly = true)
	public List<ReleaseView> group(Long releaseGroupId, long requestedAlertId) {
		if (releaseGroupId == null) {
			return List.of();
		}
		List<AlertRelease> releases = new ArrayList<>(
				this.releaseRepository.findByReleaseGroupIdOrderByIdAsc(releaseGroupId));
		releases.sort(Comparator.comparing((AlertRelease r) -> !r.getAlertId().equals(requestedAlertId))
			.thenComparing(AlertRelease::getId));
		Map<Long, List<ReleasePurgeStep>> steps = this.stepRepository
			.findByReleaseIdIn(releases.stream().map(AlertRelease::getId).toList())
			.stream()
			.collect(Collectors.groupingBy(ReleasePurgeStep::getReleaseId));
		return releases.stream()
			.map((release) -> new ReleaseView(release,
					Optional.ofNullable(steps.get(release.getId()))
						.orElse(List.of())
						.stream()
						.sorted(Comparator.comparing(ReleasePurgeStep::getDomain))
						.toList()))
			.toList();
	}

	/**
	 * 관리자의 다시 시도 (contracts/admin-release.md 2장, research 2). 다음 시도 시각을 지금으로 당긴다. 파기는 커밋 뒤
	 * {@link ReleasePurgeRunner#runOnce(long)}가 한다.
	 * @throws BusinessException {@code NOT_FOUND}: 해제 기록이 없다. {@code RELEASE_ALREADY_COMPLETED}: 이미 완료됐다
	 */
	@Transactional
	public void requestRetry(long releaseId) {
		AlertRelease release = this.releaseRepository.findById(releaseId)
			.orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
		if (release.isCompleted()) {
			throw new BusinessException(ErrorCode.RELEASE_ALREADY_COMPLETED);
		}
		release.requestRetry(OffsetDateTime.now(this.clock));
	}

	/**
	 * 해제 한 건의 현재 상태와 단계(ALERT, SEARCH, DENSITY, REPORT 순).
	 * @throws BusinessException {@code NOT_FOUND}: 해제 기록이 없다
	 */
	@Transactional(readOnly = true)
	public ReleaseView view(long releaseId) {
		AlertRelease release = this.releaseRepository.findById(releaseId)
			.orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
		return new ReleaseView(release,
				this.stepRepository.findByReleaseId(releaseId)
					.stream()
					.sorted(Comparator.comparing(ReleasePurgeStep::getDomain))
					.toList());
	}

	/**
	 * 해제 확정 결과.
	 * @param alreadyReleased 요청 전에 이미 해제돼 있었는지
	 * @param releaseGroupId 묶음 번호. 해제 기록 없이 해제된 경보면 {@code null}
	 * @param releasedAt 요청받은 경보의 해제 시각
	 */
	public record ReleaseOutcome(boolean alreadyReleased, Long releaseGroupId, OffsetDateTime releasedAt) {
	}

	/** 해제 기록 한 건과 그 파기 단계. */
	public record ReleaseView(AlertRelease release, List<ReleasePurgeStep> steps) {
	}

}
