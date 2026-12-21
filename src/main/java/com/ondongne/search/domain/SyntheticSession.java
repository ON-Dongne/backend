package com.ondongne.search.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * TEST 경보 전용 합성 참여자 세션 엔티티 (C8, data-model.md {@code synthetic_sessions}).
 * 실제 {@code search_sessions}와 완전히 분리된다.
 */
@Entity
@Table(name = "synthetic_sessions")
public class SyntheticSession {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "synthetic_session_id")
	private Long id;

	@Column(name = "alert_id", nullable = false)
	private Long alertId;

	@Column(name = "participant_no", nullable = false)
	private int participantNo;

	@Column(name = "batch_id", nullable = false)
	private UUID batchId;

	@Column(name = "created_by", nullable = false)
	private Long createdBy;

	@Column(name = "created_at", nullable = false)
	private OffsetDateTime createdAt;

	protected SyntheticSession() {
	}

	private SyntheticSession(Long alertId, int participantNo, UUID batchId, Long createdBy, OffsetDateTime createdAt) {
		this.alertId = alertId;
		this.participantNo = participantNo;
		this.batchId = batchId;
		this.createdBy = createdBy;
		this.createdAt = createdAt;
	}

	public static SyntheticSession create(long alertId, int participantNo, UUID batchId, long createdBy,
			OffsetDateTime createdAt) {
		return new SyntheticSession(alertId, participantNo, batchId, createdBy, createdAt);
	}

	public Long getId() {
		return this.id;
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public int getParticipantNo() {
		return this.participantNo;
	}

	public UUID getBatchId() {
		return this.batchId;
	}

	public Long getCreatedBy() {
		return this.createdBy;
	}

	public OffsetDateTime getCreatedAt() {
		return this.createdAt;
	}

}
