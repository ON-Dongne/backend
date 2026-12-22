package com.ondongne.alert.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 출처별 검증·호출 상태 (data-model.md {@code source_states}). 두 출처 행은 마이그레이션이 미리 넣는다.
 */
@Entity
@Table(name = "source_states")
public class SourceState {

	@Id
	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private AlertSource source;

	@Column(nullable = false)
	private boolean verified;

	private OffsetDateTime verifiedAt;

	/** 변환을 확인한 관리자 사용자 ID. */
	private Long verifiedBy;

	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private UnverifiedReason unverifiedReason;

	private OffsetDateTime lastCallAt;

	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private SyncResult lastResult;

	/** 마지막 정상 호출(0건 포함). */
	private OffsetDateTime lastSuccessAt;

	@JdbcTypeCode(SqlTypes.SMALLINT)
	@Column(nullable = false)
	private int consecutiveFailures;

	protected SourceState() {
	}

	/**
	 * 호출 결과를 반영한다. 정상이면 연속 실패를 0으로 돌리고, 장애면 1 올린다. 키 없음은 연속 실패를 바꾸지 않는다.
	 */
	public void recordCall(SyncResult result, OffsetDateTime calledAt) {
		this.lastCallAt = calledAt;
		this.lastResult = result;
		if (result.isSuccess()) {
			this.lastSuccessAt = calledAt;
			this.consecutiveFailures = 0;
		}
		else if (result.isFailure()) {
			this.consecutiveFailures = Math.min(this.consecutiveFailures + 1, Short.MAX_VALUE);
		}
	}

	/** 관리자가 변환이 맞다고 확인했다(research 4절). */
	public void markVerified(long adminId, OffsetDateTime at) {
		this.verified = true;
		this.verifiedAt = at;
		this.verifiedBy = adminId;
		this.unverifiedReason = null;
	}

	/** 미검증으로 두고 사유를 남긴다. 확인한 관리자·시각도 지운다. */
	public void markUnverified(UnverifiedReason reason) {
		if (reason == null) {
			throw new IllegalArgumentException("미검증 사유가 없다");
		}
		this.verified = false;
		this.verifiedAt = null;
		this.verifiedBy = null;
		this.unverifiedReason = reason;
	}

	public AlertSource getSource() {
		return this.source;
	}

	public boolean isVerified() {
		return this.verified;
	}

	public OffsetDateTime getVerifiedAt() {
		return this.verifiedAt;
	}

	public Long getVerifiedBy() {
		return this.verifiedBy;
	}

	public UnverifiedReason getUnverifiedReason() {
		return this.unverifiedReason;
	}

	public OffsetDateTime getLastCallAt() {
		return this.lastCallAt;
	}

	public SyncResult getLastResult() {
		return this.lastResult;
	}

	public OffsetDateTime getLastSuccessAt() {
		return this.lastSuccessAt;
	}

	public int getConsecutiveFailures() {
		return this.consecutiveFailures;
	}

}
