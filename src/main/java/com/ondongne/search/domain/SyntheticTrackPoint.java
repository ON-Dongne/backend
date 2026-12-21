package com.ondongne.search.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 합성 참여자 이동 경로 지점 엔티티 (C8, data-model.md {@code synthetic_track_points}).
 * 실제 {@code track_points}와 완전히 분리된다.
 */
@Entity
@Table(name = "synthetic_track_points")
public class SyntheticTrackPoint {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "point_id")
	private Long id;

	@Column(name = "synthetic_session_id", nullable = false)
	private Long syntheticSessionId;

	@Column(name = "seq", nullable = false)
	private int seq;

	@Column(name = "lat", nullable = false, precision = 9, scale = 6)
	private BigDecimal lat;

	@Column(name = "lng", nullable = false, precision = 9, scale = 6)
	private BigDecimal lng;

	@Column(name = "segment_no", nullable = false)
	private int segmentNo;

	@Column(name = "recorded_at", nullable = false)
	private OffsetDateTime recordedAt;

	protected SyntheticTrackPoint() {
	}

	public Long getId() {
		return this.id;
	}

	public Long getSyntheticSessionId() {
		return this.syntheticSessionId;
	}

	public int getSeq() {
		return this.seq;
	}

	public BigDecimal getLat() {
		return this.lat;
	}

	public BigDecimal getLng() {
		return this.lng;
	}

	public int getSegmentNo() {
		return this.segmentNo;
	}

	public OffsetDateTime getRecordedAt() {
		return this.recordedAt;
	}

}
