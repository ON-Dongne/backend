package com.ondongne.search.domain;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;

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
 * 세션별 방문 셀 매핑 내부 테이블 (data-model.md {@code density_cell_visits}).
 * 공개 API에 노출하지 않으며 경보 해제 시 전량 삭제된다.
 */
@Entity
@Table(name = "density_cell_visits")
@IdClass(DensityCellVisit.VisitId.class)
public class DensityCellVisit {

	@Id
	@Column(name = "alert_id", nullable = false)
	private Long alertId;

	@Id
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "cell_hash", nullable = false, length = 8, columnDefinition = "char(8)")
	private String cellHash;

	@Id
	@Column(name = "session_key", nullable = false, length = 40)
	private String sessionKey;

	@Column(name = "participant_key", nullable = false, length = 40)
	private String participantKey;

	@Enumerated(EnumType.STRING)
	@Column(name = "source_type", nullable = false, length = 16)
	private DensitySourceType sourceType;

	@Column(name = "updated_at", nullable = false)
	private OffsetDateTime updatedAt;

	protected DensityCellVisit() {
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public String getCellHash() {
		return this.cellHash;
	}

	public String getSessionKey() {
		return this.sessionKey;
	}

	public String getParticipantKey() {
		return this.participantKey;
	}

	public DensitySourceType getSourceType() {
		return this.sourceType;
	}

	public OffsetDateTime getUpdatedAt() {
		return this.updatedAt;
	}

	public static class VisitId implements Serializable {

		private Long alertId;

		private String cellHash;

		private String sessionKey;

		public VisitId() {
		}

		public VisitId(Long alertId, String cellHash, String sessionKey) {
			this.alertId = alertId;
			this.cellHash = cellHash;
			this.sessionKey = sessionKey;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof VisitId that)) {
				return false;
			}
			return Objects.equals(this.alertId, that.alertId) && Objects.equals(this.cellHash, that.cellHash)
					&& Objects.equals(this.sessionKey, that.sessionKey);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.alertId, this.cellHash, this.sessionKey);
		}

	}

}
