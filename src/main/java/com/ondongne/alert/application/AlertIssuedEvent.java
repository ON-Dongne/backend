package com.ondongne.alert.application;

/**
 * 모의 경보가 저장됐음을 알린다. 원문이나 좌표는 싣지 않고 번호만 준다(FR-025).
 */
public record AlertIssuedEvent(long alertId) {
}
