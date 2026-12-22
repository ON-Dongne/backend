package com.ondongne.alert.domain;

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
 * 출처 호출 한 번의 기록 (data-model.md {@code sync_calls}). 실명·좌표·원문·원본 응답은 담지 않는다(FR-009). 건수만 남긴다.
 */
@Entity
@Table(name = "sync_calls")
public class SyncCall {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "call_id")
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertSource source;

	@Column(nullable = false)
	private OffsetDateTime startedAt;

	private OffsetDateTime finishedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private SyncResult result;

	/** 출처가 준 결과 코드 또는 HTTP 상태. */
	@Column(length = 20)
	private String sourceCode;

	@Column(nullable = false)
	private int receivedCount;

	@Column(nullable = false)
	private int matchedCount;

	@Column(nullable = false)
	private int createdCount;

	@Column(nullable = false)
	private int updatedCount;

	@Column(nullable = false)
	private int skippedReleasedCount;

	@Column(nullable = false)
	private int missedCount;

	@Column(nullable = false)
	private int skippedInvalidCount;

	protected SyncCall() {
	}

	private SyncCall(AlertSource source, OffsetDateTime startedAt, OffsetDateTime finishedAt, SyncResult result,
			String sourceCode, SyncCounts counts) {
		if (source == AlertSource.TEST) {
			throw new IllegalArgumentException("TEST 출처는 호출 기록이 없다");
		}
		this.source = source;
		this.startedAt = startedAt;
		this.finishedAt = finishedAt;
		this.result = result;
		this.sourceCode = sourceCode;
		this.receivedCount = counts.received();
		this.matchedCount = counts.matched();
		this.createdCount = counts.created();
		this.updatedCount = counts.updated();
		this.skippedReleasedCount = counts.skippedReleased();
		this.missedCount = counts.missed();
		this.skippedInvalidCount = counts.skippedInvalid();
	}

	public static SyncCall finished(AlertSource source, OffsetDateTime startedAt, OffsetDateTime finishedAt,
			SyncResult result, String sourceCode, SyncCounts counts) {
		return new SyncCall(source, startedAt, finishedAt, result, sourceCode, counts);
	}

	public Long getId() {
		return this.id;
	}

	public AlertSource getSource() {
		return this.source;
	}

	public OffsetDateTime getStartedAt() {
		return this.startedAt;
	}

	public OffsetDateTime getFinishedAt() {
		return this.finishedAt;
	}

	public SyncResult getResult() {
		return this.result;
	}

	public String getSourceCode() {
		return this.sourceCode;
	}

	public SyncCounts getCounts() {
		return new SyncCounts(this.receivedCount, this.matchedCount, this.createdCount, this.updatedCount,
				this.skippedReleasedCount, this.missedCount, this.skippedInvalidCount);
	}

}
