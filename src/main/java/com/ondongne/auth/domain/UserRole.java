package com.ondongne.auth.domain;

/**
 * 사용자 권한 역할 (data-model.md {@code users.role}).
 */
public enum UserRole {

	USER, ADMIN;

	public String authority() {
		return "ROLE_" + name();
	}

}
