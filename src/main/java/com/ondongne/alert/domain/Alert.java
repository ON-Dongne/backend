package com.ondongne.alert.domain;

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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/**
 * 경보 (data-model.md {@code alerts}). 실종자 행은 해제 뒤 파기되어 없을 수 있으므로 {@link #getMissingPerson()}은
 * {@code null}일 수 있다.
 */
@Entity
@Table(name = "alerts")
public class Alert {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "alert_id")
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertSource source;

	@Column(name = "is_seed", nullable = false)
	private boolean seed;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertStatus status;

	@Column(length = 100)
	private String regionName;

	@Column(nullable = false, length = 200)
	private String lastSeenAddr;

	@Column(nullable = false, precision = 9, scale = 6)
	private BigDecimal lastSeenLat;

	@Column(nullable = false, precision = 9, scale = 6)
	private BigDecimal lastSeenLng;

	@Column(nullable = false, columnDefinition = "text")
	private String rawMessage;

	@Column(nullable = false)
	private OffsetDateTime issuedAt;

	private OffsetDateTime releasedAt;

	/** 발령한 관리자 사용자 ID. auth 도메인에 외래 키를 걸지 않는다. */
	private Long issuedBy;

	@OneToOne(mappedBy = "alert", fetch = FetchType.LAZY)
	private MissingPerson missingPerson;

	protected Alert() {
	}

	private Alert(AlertSource source, boolean seed, String regionName, String lastSeenAddr, BigDecimal lastSeenLat,
			BigDecimal lastSeenLng, String rawMessage, OffsetDateTime issuedAt, Long issuedBy) {
		this.source = source;
		this.seed = seed;
		this.status = AlertStatus.ACTIVE;
		this.regionName = regionName;
		this.lastSeenAddr = lastSeenAddr;
		this.lastSeenLat = lastSeenLat;
		this.lastSeenLng = lastSeenLng;
		this.rawMessage = rawMessage;
		this.issuedAt = issuedAt;
		this.issuedBy = issuedBy;
	}

	/**
	 * 진행 중인 TEST 경보를 만든다. 모의 발령과 시드가 쓴다.
	 */
	public static Alert issueTest(boolean seed, String regionName, String lastSeenAddr, BigDecimal lastSeenLat,
			BigDecimal lastSeenLng, String rawMessage, OffsetDateTime issuedAt, Long issuedBy) {
		return new Alert(AlertSource.TEST, seed, regionName, lastSeenAddr, lastSeenLat, lastSeenLng, rawMessage,
				issuedAt, issuedBy);
	}

	/**
	 * 경보를 해제한다. 이미 해제된 경보는 그대로 둔다(되돌리지 않는다).
	 */
	public void release(OffsetDateTime releasedAt) {
		if (this.status == AlertStatus.RELEASED) {
			return;
		}
		this.status = AlertStatus.RELEASED;
		this.releasedAt = releasedAt;
	}

	public boolean isActive() {
		return this.status == AlertStatus.ACTIVE;
	}

	void attachMissingPerson(MissingPerson missingPerson) {
		this.missingPerson = missingPerson;
	}

	public Long getId() {
		return this.id;
	}

	public AlertSource getSource() {
		return this.source;
	}

	public boolean isSeed() {
		return this.seed;
	}

	public AlertStatus getStatus() {
		return this.status;
	}

	public String getRegionName() {
		return this.regionName;
	}

	public String getLastSeenAddr() {
		return this.lastSeenAddr;
	}

	public BigDecimal getLastSeenLat() {
		return this.lastSeenLat;
	}

	public BigDecimal getLastSeenLng() {
		return this.lastSeenLng;
	}

	public String getRawMessage() {
		return this.rawMessage;
	}

	public OffsetDateTime getIssuedAt() {
		return this.issuedAt;
	}

	public OffsetDateTime getReleasedAt() {
		return this.releasedAt;
	}

	public Long getIssuedBy() {
		return this.issuedBy;
	}

	public MissingPerson getMissingPerson() {
		return this.missingPerson;
	}

}
