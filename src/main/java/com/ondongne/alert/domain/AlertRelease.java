package com.ondongne.alert.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * 경보 한 건의 공식 해제 기록이자 감사 이력 (005 data-model.md {@code alert_releases}). 경보 원자료가 파기돼도 남는다.
 * 실명, 가린 이름, 좌표, 원문, 장소, 사진 경로를 두지 않는다(FR-019).
 *
 * <p>함께 해제된 경보는 요청받은 경보의 해제 번호를 {@code releaseGroupId}로 갖는다. 그래서 번호를 insert 전에
 * {@code AlertReleaseRepository.nextReleaseId()}로 받아 넣고, {@link Persistable}로 새 행임을 알린다.
 *
 * <p>상태 전이는 data-model.md 3장을 따른다. 허용되지 않는 전이는 {@link IllegalStateException}으로 막는다.
 */
@Entity
@Table(name = "alert_releases")
public class AlertRelease implements Persistable<Long> {

	@Id
	@Column(name = "release_id")
	private Long id;

	@Column(nullable = false)
	private Long alertId;

	@Column(nullable = false)
	private Long releaseGroupId;

	/** 관리자 사용자 번호. auth 도메인에 외래 키를 걸지 않는다. */
	@Column(nullable = false)
	private Long releasedBy;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private ReleaseReason reason;

	/** 해제 시점의 {@code alerts.source} 사본. */
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertSource source;

	@Column(name = "is_test", nullable = false)
	private boolean test;

	@Column(nullable = false)
	private OffsetDateTime releasedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private PurgeStatus purgeStatus;

	/** 스케줄러가 다음에 볼 시각. {@link PurgeStatus#COMPLETED}면 비어 있다. */
	private OffsetDateTime nextAttemptAt;

	/** 확인 파기를 할 수 있는 가장 이른 시각. */
	@Column(nullable = false)
	private OffsetDateTime verifyAfter;

	private OffsetDateTime completedAt;

	@Transient
	private boolean isNew;

	protected AlertRelease() {
	}

	private AlertRelease(long id, long alertId, long releaseGroupId, long releasedBy, ReleaseReason reason,
			AlertSource source, OffsetDateTime releasedAt, OffsetDateTime verifyAfter) {
		this.id = id;
		this.alertId = alertId;
		this.releaseGroupId = releaseGroupId;
		this.releasedBy = releasedBy;
		this.reason = reason;
		this.source = source;
		this.test = (source == AlertSource.TEST);
		this.releasedAt = releasedAt;
		this.purgeStatus = PurgeStatus.IN_PROGRESS;
		// 첫 시도가 끝나기 전에 서버가 멈춰도 스케줄러가 바로 이어받는다
		this.nextAttemptAt = releasedAt;
		this.verifyAfter = verifyAfter;
		this.isNew = true;
	}

	/**
	 * 해제된 경보의 해제 기록을 만든다(research 1). 상태는 {@link PurgeStatus#IN_PROGRESS}다.
	 * @param releaseId insert 전에 받은 해제 번호
	 * @param releaseGroupId 묶음 번호. 요청받은 경보면 {@code releaseId}와 같다
	 * @param alert 이미 {@link Alert#release}로 해제한 경보
	 * @param verifyDelay 해제 뒤 확인 파기까지 기다리는 시간({@code ondongne.release.verify-delay})
	 * @throws IllegalStateException 경보가 아직 해제되지 않았을 때
	 */
	public static AlertRelease open(long releaseId, long releaseGroupId, Alert alert, long releasedBy,
			ReleaseReason reason, Duration verifyDelay) {
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(verifyDelay, "verifyDelay");
		if (alert.getStatus() != AlertStatus.RELEASED || alert.getReleasedAt() == null) {
			throw new IllegalStateException("해제되지 않은 경보에는 해제 기록을 만들 수 없다");
		}
		OffsetDateTime releasedAt = alert.getReleasedAt();
		return new AlertRelease(releaseId, alert.getId(), releaseGroupId, releasedBy, reason, alert.getSource(),
				releasedAt, releasedAt.plus(verifyDelay));
	}

	/**
	 * 첫 파기나 재시도에서 실행한 단계가 모두 성공했다. {@link PurgeStatus#VERIFYING}으로 바꾸고 확인 파기 시각을 잡는다.
	 */
	public void markStepsDone() {
		requireStatus(PurgeStatus.IN_PROGRESS, PurgeStatus.RETRY_NEEDED);
		this.purgeStatus = PurgeStatus.VERIFYING;
		this.nextAttemptAt = this.verifyAfter;
	}

	/**
	 * 한 단계 이상 실패했다. 첫 파기, 재시도, 확인 파기 어디서든 {@link PurgeStatus#RETRY_NEEDED}로 바꾼다.
	 * @param nextAttemptAt 재시도 간격을 더한 다음 시도 시각
	 */
	public void markRetryNeeded(OffsetDateTime nextAttemptAt) {
		requireStatus(PurgeStatus.IN_PROGRESS, PurgeStatus.RETRY_NEEDED, PurgeStatus.VERIFYING);
		this.purgeStatus = PurgeStatus.RETRY_NEEDED;
		this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
	}

	/**
	 * 확인 파기에서 늦게 커밋된 기록을 지웠다. {@link PurgeStatus#VERIFYING}을 유지하고 다음 주기에 다시 확인한다.
	 */
	public void keepVerifying(OffsetDateTime nextAttemptAt) {
		requireStatus(PurgeStatus.VERIFYING);
		this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
	}

	/**
	 * 확인 파기에서 지운 건수가 0이다. {@link PurgeStatus#COMPLETED}로 바꾼다.
	 * @throws IllegalStateException {@code verifyAfter} 전이거나 확인 중이 아닐 때
	 */
	public void complete(OffsetDateTime now) {
		requireStatus(PurgeStatus.VERIFYING);
		if (!canVerify(now)) {
			throw new IllegalStateException("확인 파기 시각 전에는 완료할 수 없다");
		}
		this.purgeStatus = PurgeStatus.COMPLETED;
		this.completedAt = now;
		this.nextAttemptAt = null;
	}

	/**
	 * 관리자의 다시 시도. 다음 시도 시각을 지금으로 당긴다(research 2).
	 * @throws IllegalStateException 이미 완료됐을 때(API는 {@code RELEASE_ALREADY_COMPLETED})
	 */
	public void requestRetry(OffsetDateTime now) {
		if (!this.purgeStatus.isRetryable()) {
			throw new IllegalStateException("완료된 해제는 다시 시도할 수 없다");
		}
		this.nextAttemptAt = Objects.requireNonNull(now, "now");
	}

	/** 확인 파기를 할 수 있는 시각이 지났는지. */
	public boolean canVerify(OffsetDateTime now) {
		return !now.isBefore(this.verifyAfter);
	}

	public boolean isCompleted() {
		return this.purgeStatus == PurgeStatus.COMPLETED;
	}

	private void requireStatus(PurgeStatus... allowed) {
		for (PurgeStatus status : allowed) {
			if (this.purgeStatus == status) {
				return;
			}
		}
		throw new IllegalStateException("허용되지 않는 파기 상태 전이: " + this.purgeStatus);
	}

	@PostLoad
	@PostPersist
	void markNotNew() {
		this.isNew = false;
	}

	@Override
	public Long getId() {
		return this.id;
	}

	@Override
	public boolean isNew() {
		return this.isNew;
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public Long getReleaseGroupId() {
		return this.releaseGroupId;
	}

	public Long getReleasedBy() {
		return this.releasedBy;
	}

	public ReleaseReason getReason() {
		return this.reason;
	}

	public AlertSource getSource() {
		return this.source;
	}

	public boolean isTest() {
		return this.test;
	}

	public OffsetDateTime getReleasedAt() {
		return this.releasedAt;
	}

	public PurgeStatus getPurgeStatus() {
		return this.purgeStatus;
	}

	public OffsetDateTime getNextAttemptAt() {
		return this.nextAttemptAt;
	}

	public OffsetDateTime getVerifyAfter() {
		return this.verifyAfter;
	}

	public OffsetDateTime getCompletedAt() {
		return this.completedAt;
	}

}
