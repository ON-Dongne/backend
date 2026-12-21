package com.ondongne.auth.api.dto;

public record AuthConfigResponse(boolean kakaoEnabled, String kakaoClientId, boolean demoLoginEnabled) {
}
