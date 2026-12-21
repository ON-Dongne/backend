package com.ondongne.alert.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 서버가 한 번만 해야 하는 일의 표시 (data-model.md {@code app_meta}). 001은 {@code seed.initialized}만 쓴다.
 */
@Entity
@Table(name = "app_meta")
public class AppMeta {

	public static final String SEED_INITIALIZED = "seed.initialized";

	@Id
	@Column(length = 50)
	private String metaKey;

	@Column(length = 200)
	private String metaValue;

	@Column(nullable = false)
	private OffsetDateTime updatedAt;

	protected AppMeta() {
	}

	public AppMeta(String metaKey, String metaValue, OffsetDateTime updatedAt) {
		this.metaKey = metaKey;
		this.metaValue = metaValue;
		this.updatedAt = updatedAt;
	}

	public String getMetaKey() {
		return this.metaKey;
	}

	public String getMetaValue() {
		return this.metaValue;
	}

	public OffsetDateTime getUpdatedAt() {
		return this.updatedAt;
	}

}
