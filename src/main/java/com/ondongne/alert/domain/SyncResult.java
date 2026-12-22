package com.ondongne.alert.domain;

/**
 * 한 번의 출처 호출 결과 (data-model.md sync_calls.result, contracts/public-sources.md 4절).
 */
public enum SyncResult {

	OK, OK_EMPTY, HTTP_ERROR, TIMEOUT, PARSE_ERROR,

	/** 하루 호출 한도 초과(긴급재난문자 게이트웨이 {@code 22}, 안전Dream {@code 80}, HTTP {@code 429}, T064). */
	RATE_LIMITED,

	SKIPPED_NO_KEY;

	/** 정상 조회(0건 포함). 안전Dream 누락 계산은 이때만 센다. */
	public boolean isSuccess() {
		return this == OK || this == OK_EMPTY;
	}

	/** 연속 실패로 세는 결과. 키 없음은 호출하지 않은 것이라 세지 않는다. 한도 초과는 세지만 출처 장애로 보지는 않는다. */
	public boolean isFailure() {
		return this == HTTP_ERROR || this == TIMEOUT || this == PARSE_ERROR || this == RATE_LIMITED;
	}

}
