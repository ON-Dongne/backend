package com.ondongne.alert.domain;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.regex.Pattern;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 해제 한 건의 도메인별 파기 결과 (005 data-model.md {@code release_purge_steps}). 해제마다 네 행을 만든다.
 *
 * <p>{@code detail}에는 숫자와 고정 이름만, {@code last_error}에는 예외의 짧은 클래스 이름만 넣는다. 예외 메시지는 경로나
 * 값이 섞일 수 있어 저장하지 않는다(research 8, FR-019). {@code last_error}는 성공한 뒤에도 비우지 않는다. 그래야 재시도를
 * 거쳐 완료된 해제도 이력에서 어느 도메인이 실패했었는지 알 수 있다(FR-018, US4/AC2).
 *
 * <p>상태 전이(data-model.md 3장): {@code PENDING} → {@code DONE}/{@code FAILED}, {@code FAILED} → 재시도에서
 * {@code DONE}/{@code FAILED}. 확인 파기는 {@code DONE} 단계를 다시 불러 건수만 더하고, 실패하면 {@code FAILED}로 바꾼다.
 */
@Entity
@Table(name = "release_purge_steps")
@IdClass(ReleasePurgeStep.StepId.class)
public class ReleasePurgeStep {

	/** {@code 이름=숫자}를 쉼표로 이은 꼴만 받는다(예: {@code trackPoints=12,sessions=2}). */
	private static final Pattern DETAIL = Pattern.compile("[A-Za-z]+=\\d+(,[A-Za-z]+=\\d+)*");

	private static final int DETAIL_MAX = 200;

	private static final int ERROR_MAX = 80;

	@Id
	@Column(name = "release_id", nullable = false)
	private Long releaseId;

	@Id
	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private PurgeDomain domain;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private StepStatus status;

	/** 이 도메인에서 지운 건수의 누적 합(확인 파기 포함). */
	@Column(nullable = false)
	private int deletedCount;

	/** 마지막 성공 시도의 건수 내역. */
	@Column(length = DETAIL_MAX)
	private String detail;

	@JdbcTypeCode(SqlTypes.SMALLINT)
	@Column(nullable = false)
	private int attempts;

	private OffsetDateTime lastAttemptAt;

	@Column(length = ERROR_MAX)
	private String lastError;

	protected ReleasePurgeStep() {
	}

	private ReleasePurgeStep(long releaseId, PurgeDomain domain) {
		this.releaseId = releaseId;
		this.domain = Objects.requireNonNull(domain, "domain");
		this.status = StepStatus.PENDING;
	}

	/** 해제 확정 때 {@code PENDING} 단계를 만든다. */
	public static ReleasePurgeStep pending(long releaseId, PurgeDomain domain) {
		return new ReleasePurgeStep(releaseId, domain);
	}

	/**
	 * 단계 실행이 성공했다. 건수를 누적하고 {@code DONE}으로 바꾼다. 확인 파기에서 다시 부를 때도 쓴다. 전에 실패했으면
	 * 그 실패 이름({@code lastError})은 남긴다.
	 * @param deleted 이번 시도에서 지운 건수
	 * @param detail {@code 이름=숫자} 꼴 내역. 비어 있을 수 있다
	 * @throws IllegalArgumentException 건수가 음수이거나 내역이 정해진 꼴이 아닐 때
	 */
	public void succeed(int deleted, String detail, OffsetDateTime now) {
		if (deleted < 0) {
			throw new IllegalArgumentException("지운 건수는 음수일 수 없다");
		}
		if (detail != null && !detail.isEmpty()
				&& (detail.length() > DETAIL_MAX || !DETAIL.matcher(detail).matches())) {
			throw new IllegalArgumentException("파기 내역은 이름=숫자 꼴만 받는다");
		}
		this.attempts++;
		this.lastAttemptAt = Objects.requireNonNull(now, "now");
		this.deletedCount = Math.addExact(this.deletedCount, deleted);
		this.detail = (detail == null || detail.isEmpty()) ? null : detail;
		this.status = StepStatus.DONE;
	}

	/**
	 * 단계 실행이 실패했다. {@code FAILED}로 바꾸고 예외의 짧은 클래스 이름만 남긴다.
	 */
	public void fail(Throwable error, OffsetDateTime now) {
		this.attempts++;
		this.lastAttemptAt = Objects.requireNonNull(now, "now");
		this.status = StepStatus.FAILED;
		this.lastError = errorName(error);
	}

	/** 아직 성공하지 못해 다시 불러야 하는 단계인지. */
	public boolean needsRun() {
		return this.status != StepStatus.DONE;
	}

	static String errorName(Throwable error) {
		if (error == null) {
			return "Unknown";
		}
		String name = error.getClass().getSimpleName();
		if (name.isEmpty()) {
			String full = error.getClass().getName();
			name = full.substring(full.lastIndexOf('.') + 1);
		}
		return (name.length() > ERROR_MAX) ? name.substring(0, ERROR_MAX) : name;
	}

	public Long getReleaseId() {
		return this.releaseId;
	}

	public PurgeDomain getDomain() {
		return this.domain;
	}

	public StepStatus getStatus() {
		return this.status;
	}

	public int getDeletedCount() {
		return this.deletedCount;
	}

	public String getDetail() {
		return this.detail;
	}

	public int getAttempts() {
		return this.attempts;
	}

	public OffsetDateTime getLastAttemptAt() {
		return this.lastAttemptAt;
	}

	public String getLastError() {
		return this.lastError;
	}

	public static class StepId implements Serializable {

		private Long releaseId;

		private PurgeDomain domain;

		protected StepId() {
		}

		public StepId(Long releaseId, PurgeDomain domain) {
			this.releaseId = releaseId;
			this.domain = domain;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof StepId that)) {
				return false;
			}
			return Objects.equals(this.releaseId, that.releaseId) && this.domain == that.domain;
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.releaseId, this.domain);
		}

	}

}
