package com.ondongne.auth.api;

import java.security.Principal;

import com.ondongne.auth.domain.UserRole;

/**
 * Spring Security 컨텍스트에 담기는 현재 로그인 사용자.
 * {@link #getName()}은 다른 도메인(001 {@code alerts.issued_by} 등)이 바로 쓸 수 있게 십진수 사용자 ID 문자열을
 * 돌려준다 (contracts/auth.md).
 */
public record AuthUser(long userId, UserRole role) implements Principal {

	@Override
	public String getName() {
		return Long.toString(this.userId);
	}

}
