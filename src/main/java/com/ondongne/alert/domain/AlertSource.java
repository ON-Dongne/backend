package com.ondongne.alert.domain;

/**
 * 경보 출처 (data-model.md alerts.source). 001의 모의 발령(TEST)과 003이 수집하는 두 공공 출처다.
 */
public enum AlertSource {

	/** 001 모의 발령·시드. 수집기가 만들거나 고치지 않는다(FR-006). */
	TEST,

	/** 행정안전부 긴급재난문자. 유일 키는 {@code msg_sn}. */
	DISASTER_SMS,

	/** 경찰청 안전Dream 실종경보. 유일 키는 {@code safe182_id}. */
	SAFE182

}
