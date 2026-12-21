package com.ondongne.search.domain;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 공개 조회 및 지도 표시용 비식별 밀집도 셀 구체화 테이블 (data-model.md {@code density_cells}).
 * 참여자 수가 0인 셀은 저장하지 않는다.
 */
@Entity
@Table(name = "density_cells")
@IdClass(DensityCell.CellId.class)
public class DensityCell {

	@Id
	@Column(name = "alert_id", nullable = false)
	private Long alertId;

	@Id
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "cell_hash", nullable = false, length = 8, columnDefinition = "char(8)")
	private String cellHash;

	@Column(name = "participant_count", nullable = false)
	private int participantCount;

	@Column(name = "level", nullable = false)
	private short level;

	@Column(name = "updated_at", nullable = false)
	private OffsetDateTime updatedAt;

	protected DensityCell() {
	}

	public static short levelFor(int participantCount) {
		if (participantCount >= 5) {
			return 3;
		}
		if (participantCount >= 3) {
			return 2;
		}
		return 1;
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public String getCellHash() {
		return this.cellHash;
	}

	public int getParticipantCount() {
		return this.participantCount;
	}

	public short getLevel() {
		return this.level;
	}

	public OffsetDateTime getUpdatedAt() {
		return this.updatedAt;
	}

	public static class CellId implements Serializable {

		private Long alertId;

		private String cellHash;

		public CellId() {
		}

		public CellId(Long alertId, String cellHash) {
			this.alertId = alertId;
			this.cellHash = cellHash;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof CellId that)) {
				return false;
			}
			return Objects.equals(this.alertId, that.alertId) && Objects.equals(this.cellHash, that.cellHash);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.alertId, this.cellHash);
		}

	}

}
