package com.ondongne.push.api.dto;

/**
 * @param publicKey 알림을 켤 때 쓰는 공개 키. 기능이 꺼져 있으면 {@code null}
 */
public record PushConfigResponse(boolean enabled, String publicKey) {
}
