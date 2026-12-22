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
 * 두 출처 경보를 묶는 사건 (data-model.md {@code incidents}). 한 사건에 출처마다 경보 하나까지이며 서비스에서 확인한다.
 */
@Entity
@Table(name = "incidents")
public class Incident {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "incident_id")
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private IncidentLinkType linkedBy;

	/** 관리자가 연결했을 때만 있다. auth 도메인에 외래 키를 걸지 않는다. */
	private Long linkedAdminId;

	@Column(nullable = false)
	private OffsetDateTime createdAt;

	protected Incident() {
	}

	private Incident(IncidentLinkType linkedBy, Long linkedAdminId, OffsetDateTime createdAt) {
		this.linkedBy = linkedBy;
		this.linkedAdminId = linkedAdminId;
		this.createdAt = createdAt;
	}

	public static Incident auto(OffsetDateTime createdAt) {
		return new Incident(IncidentLinkType.AUTO, null, createdAt);
	}

	public static Incident byAdmin(long adminId, OffsetDateTime createdAt) {
		return new Incident(IncidentLinkType.ADMIN, adminId, createdAt);
	}

	public Long getId() {
		return this.id;
	}

	public IncidentLinkType getLinkedBy() {
		return this.linkedBy;
	}

	public Long getLinkedAdminId() {
		return this.linkedAdminId;
	}

	public OffsetDateTime getCreatedAt() {
		return this.createdAt;
	}

}
