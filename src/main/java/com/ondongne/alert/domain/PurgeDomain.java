package com.ondongne.alert.domain;

/**
 * 파기 단계의 도메인 (005 data-model.md {@code release_purge_steps.domain}). 선언 순서가 실행 순서다(research 2).
 */
public enum PurgeDomain {

	/** 경보 원자료, 실종자, 착의, 사진(005 {@code AlertPurgeService}). */
	ALERT,

	/** 수색 위치 기록과 세션(002). */
	SEARCH,

	/** 발길 밀집도와 합성 경로(004). */
	DENSITY,

	/** 목격 제보와 제보 사진(004). */
	REPORT

}
