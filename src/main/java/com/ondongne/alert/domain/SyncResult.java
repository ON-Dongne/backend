package com.ondongne.alert.domain;

/**
 * 한 번의 출처 호출 결과 (data-model.md sync_calls.result, contracts/public-sources.md 4절).
 */
public enum SyncResult {

	OK, OK_EMPTY, HTTP_ERROR, TIMEOUT, PARSE_ERROR, SKIPPED_NO_KEY;

	/** 정상 조회(0건 포함). 안전Dream 누락 계산은 이때만 센다. */
	public boolean isSuccess() {
		return this == OK || this == OK_EMPTY;
	}

	/** 출처 장애로 본 실패. 키 없음은 호출하지 않은 것이라 실패로 세지 않는다. */
	public boolean isFailure() {
		return this == HTTP_ERROR || this == TIMEOUT || this == PARSE_ERROR;
	}

}
