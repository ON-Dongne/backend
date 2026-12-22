package com.ondongne.alert.domain;

/**
 * 공식 해제 근거 (005 data-model.md {@code alert_releases.reason}, research 9). 자유 입력은 받지 않는다.
 */
public enum ReleaseReason {

	/** 실종자 발견. */
	FOUND,

	/** 출처의 해제 확인. */
	SOURCE_CONFIRMED,

	/** 오발령 또는 시험. */
	ERROR_OR_TEST

}
