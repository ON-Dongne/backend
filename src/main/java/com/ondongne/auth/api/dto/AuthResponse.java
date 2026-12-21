package com.ondongne.auth.api.dto;

public record AuthResponse(String accessToken, long expiresIn, UserSummaryResponse user) {
}
