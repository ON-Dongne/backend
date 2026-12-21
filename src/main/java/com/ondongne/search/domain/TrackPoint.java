package com.ondongne.search.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * 수색 이동 경로 지점 (data-model.md {@code track_points}).
 */
@Entity
@Table(name = "track_points")
public class TrackPoint {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "point_id")
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "session_id", nullable = false)
	private SearchSession session;

	@Column(nullable = false)
	private int clientSeq;

	@Column(nullable = false, precision = 9, scale = 6)
	private BigDecimal lat;

	@Column(nullable = false, precision = 9, scale = 6)
	private BigDecimal lng;

	@Column(name = "accuracy_m", nullable = false, precision = 6, scale = 2)
	private BigDecimal accuracyM;

	@Column(nullable = false)
	private OffsetDateTime recordedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 25)
	private TrackFilterStatus filterStatus;

	private Integer segmentNo;

	@Column(nullable = false)
	private OffsetDateTime createdAt;

	protected TrackPoint() {
	}

	public Long getId() {
		return this.id;
	}

	public int getClientSeq() {
		return this.clientSeq;
	}

	public BigDecimal getLat() {
		return this.lat;
	}

	public BigDecimal getLng() {
		return this.lng;
	}

	public BigDecimal getAccuracyM() {
		return this.accuracyM;
	}

	public OffsetDateTime getRecordedAt() {
		return this.recordedAt;
	}

	public TrackFilterStatus getFilterStatus() {
		return this.filterStatus;
	}

	public Integer getSegmentNo() {
		return this.segmentNo;
	}

	public OffsetDateTime getCreatedAt() {
		return this.createdAt;
	}

}
