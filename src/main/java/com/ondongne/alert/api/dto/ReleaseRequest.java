package com.ondongne.alert.api.dto;

/**
 * 공식 해제 요청 (005 contracts/admin-release.md 1장).
 * @param reason {@code FOUND}, {@code SOURCE_CONFIRMED}, {@code ERROR_OR_TEST} 중 하나
 */
public record ReleaseRequest(String reason) {
}
