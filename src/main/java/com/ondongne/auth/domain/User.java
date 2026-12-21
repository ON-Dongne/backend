package com.ondongne.auth.domain;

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
 * 서비스 참여자 계정 (data-model.md {@code users}). 실명·전화번호 등 과도한 개인정보는 저장하지 않는다.
 */
@Entity
@Table(name = "users")
public class User {

	private static final int MAX_NICKNAME_LENGTH = 40;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "user_id")
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AuthProvider provider;

	@Column(nullable = false, length = 100)
	private String providerUserId;

	@Column(nullable = false, length = 40)
	private String nickname;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private UserRole role;

	@Column(nullable = false)
	private OffsetDateTime createdAt;

	protected User() {
	}

	private User(AuthProvider provider, String providerUserId, String nickname, UserRole role,
			OffsetDateTime createdAt) {
		this.provider = provider;
		this.providerUserId = providerUserId;
		this.nickname = normalizeNickname(nickname);
		this.role = role;
		this.createdAt = createdAt;
	}

	public static User register(AuthProvider provider, String providerUserId, String nickname, UserRole role,
			OffsetDateTime createdAt) {
		return new User(provider, providerUserId, nickname, role, createdAt);
	}

	public void updateNickname(String nickname) {
		this.nickname = normalizeNickname(nickname);
	}

	private static String normalizeNickname(String nickname) {
		if (nickname == null || nickname.isBlank()) {
			return "이웃";
		}
		String trimmed = nickname.trim();
		return (trimmed.length() > MAX_NICKNAME_LENGTH) ? trimmed.substring(0, MAX_NICKNAME_LENGTH) : trimmed;
	}

	public Long getId() {
		return this.id;
	}

	public AuthProvider getProvider() {
		return this.provider;
	}

	public String getProviderUserId() {
		return this.providerUserId;
	}

	public String getNickname() {
		return this.nickname;
	}

	public UserRole getRole() {
		return this.role;
	}

	public OffsetDateTime getCreatedAt() {
		return this.createdAt;
	}

}
