package com.ondongne.search.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 시민 수색 세션 (data-model.md {@code search_sessions}). 실종자·목격 장소 식별 정보는 두지 않는다(FR-024).
 */
@Entity
@Table(name = "search_sessions")
public class SearchSession {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "session_id")
	private Long id;

	@Column(nullable = false)
	private Long alertId;

	@Column(nullable = false)
	private Long userId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private SearchSessionStatus status;

	@Column(nullable = false)
	private OffsetDateTime startedAt;

	private OffsetDateTime endedAt;

	private OffsetDateTime purgedAt;

	@Column(name = "distance_m", nullable = false)
	private int distanceM;

	@Column(nullable = false)
	private int validPointCount;

	protected SearchSession() {
	}

	private SearchSession(Long alertId, Long userId, OffsetDateTime startedAt) {
		this.alertId = alertId;
		this.userId = userId;
		this.status = SearchSessionStatus.ACTIVE;
		this.startedAt = startedAt;
		this.distanceM = 0;
		this.validPointCount = 0;
	}

	public static SearchSession start(long alertId, long userId, OffsetDateTime startedAt) {
		return new SearchSession(alertId, userId, startedAt);
	}

	public void updateEvaluation(int distanceM, int validPointCount) {
		this.distanceM = Math.max(0, distanceM);
		this.validPointCount = Math.max(0, validPointCount);
	}

	public void complete(OffsetDateTime endedAt) {
		if (this.status != SearchSessionStatus.ACTIVE) {
			return;
		}
		this.status = SearchSessionStatus.COMPLETED;
		this.endedAt = endedAt;
	}

	public void purge(OffsetDateTime now) {
		if (this.status == SearchSessionStatus.PURGED) {
			return;
		}
		if (this.status == SearchSessionStatus.ACTIVE) {
			this.endedAt = now;
		}
		this.status = SearchSessionStatus.PURGED;
		this.purgedAt = now;
	}

	public Long getId() {
		return this.id;
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public Long getUserId() {
		return this.userId;
	}

	public SearchSessionStatus getStatus() {
		return this.status;
	}

	public OffsetDateTime getStartedAt() {
		return this.startedAt;
	}

	public OffsetDateTime getEndedAt() {
		return this.endedAt;
	}

	public OffsetDateTime getPurgedAt() {
		return this.purgedAt;
	}

	public int getDistanceM() {
		return this.distanceM;
	}

	public int getValidPointCount() {
		return this.validPointCount;
	}

}
