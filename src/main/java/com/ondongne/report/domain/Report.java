package com.ondongne.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
 * 시민 목격 제보 엔티티 (F18, F20, data-model.md {@code reports}).
 * 관리자만 열람 가능하며 경보 해제 시 DB 행과 사진 파일이 모두 영구 파기된다.
 */
@Entity
@Table(name = "reports")
public class Report {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "report_id")
	private Long id;

	@Column(name = "alert_id", nullable = false)
	private Long alertId;

	@Column(name = "reporter_id", nullable = false)
	private Long reporterId;

	@Column(name = "lat", nullable = false, precision = 9, scale = 6)
	private BigDecimal lat;

	@Column(name = "lng", nullable = false, precision = 9, scale = 6)
	private BigDecimal lng;

	@Column(name = "seen_at", nullable = false)
	private OffsetDateTime seenAt;

	@Column(name = "memo", nullable = false, length = 1000)
	private String memo;

	@Column(name = "photo_path", length = 255)
	private String photoPath;

	@Column(name = "photo_content_type", length = 50)
	private String photoContentType;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private ReportStatus status;

	@Column(name = "handled_by")
	private Long handledBy;

	@Column(name = "handled_at")
	private OffsetDateTime handledAt;

	@Column(name = "created_at", nullable = false)
	private OffsetDateTime createdAt;

	protected Report() {
	}

	private Report(Long alertId, Long reporterId, BigDecimal lat, BigDecimal lng, OffsetDateTime seenAt, String memo,
			String photoPath, String photoContentType, OffsetDateTime createdAt) {
		this.alertId = alertId;
		this.reporterId = reporterId;
		this.lat = lat.setScale(6, RoundingMode.HALF_UP);
		this.lng = lng.setScale(6, RoundingMode.HALF_UP);
		this.seenAt = seenAt;
		this.memo = memo;
		this.photoPath = photoPath;
		this.photoContentType = photoContentType;
		this.status = ReportStatus.UNHANDLED;
		this.createdAt = createdAt;
	}

	public static Report create(long alertId, long reporterId, BigDecimal lat, BigDecimal lng, OffsetDateTime seenAt,
			String memo, String photoPath, String photoContentType, OffsetDateTime createdAt) {
		return new Report(alertId, reporterId, lat, lng, seenAt, memo, photoPath, photoContentType, createdAt);
	}

	/**
	 * 양방향 상태 전이 (Q3=A: UNHANDLED <-> FORWARDED <-> HIDDEN).
	 * UNHANDLED로 되돌릴 때는 처리자와 처리 시각을 초기화한다.
	 */
	public void changeStatus(ReportStatus newStatus, long adminUserId, OffsetDateTime now) {
		this.status = newStatus;
		if (newStatus == ReportStatus.UNHANDLED) {
			this.handledBy = null;
			this.handledAt = null;
		}
		else {
			this.handledBy = adminUserId;
			this.handledAt = now;
		}
	}

	public Long getId() {
		return this.id;
	}

	public Long getAlertId() {
		return this.alertId;
	}

	public Long getReporterId() {
		return this.reporterId;
	}

	public BigDecimal getLat() {
		return this.lat;
	}

	public BigDecimal getLng() {
		return this.lng;
	}

	public OffsetDateTime getSeenAt() {
		return this.seenAt;
	}

	public String getMemo() {
		return this.memo;
	}

	public String getPhotoPath() {
		return this.photoPath;
	}

	public String getPhotoContentType() {
		return this.photoContentType;
	}

	public ReportStatus getStatus() {
		return this.status;
	}

	public Long getHandledBy() {
		return this.handledBy;
	}

	public OffsetDateTime getHandledAt() {
		return this.handledAt;
	}

	public OffsetDateTime getCreatedAt() {
		return this.createdAt;
	}

}
