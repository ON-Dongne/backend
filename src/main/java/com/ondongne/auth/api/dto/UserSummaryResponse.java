package com.ondongne.auth.api.dto;

import com.ondongne.auth.domain.User;
import com.ondongne.auth.domain.UserRole;

public record UserSummaryResponse(long userId, String nickname, UserRole role) {

	public static UserSummaryResponse from(User user) {
		return new UserSummaryResponse(user.getId(), user.getNickname(), user.getRole());
	}

}
