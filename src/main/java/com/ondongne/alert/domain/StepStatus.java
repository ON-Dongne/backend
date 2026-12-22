package com.ondongne.alert.domain;

/**
 * 파기 단계 하나의 상태 (005 data-model.md {@code release_purge_steps.status}, 3장).
 * {@code PENDING} → {@code DONE} 또는 {@code FAILED}, {@code FAILED} → 재시도에서 {@code DONE} 또는 {@code FAILED}.
 */
public enum StepStatus {

	PENDING,

	DONE,

	FAILED

}
