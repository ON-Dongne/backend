package com.ondongne.alert.domain;

/**
 * 목격지 좌표의 정확도 (data-model.md alerts.coord_precision, research 2-2).
 */
public enum CoordPrecision {

	/** 원문 장소를 주소 검색으로 찾은 좌표. */
	EXACT,

	/** 장소를 찾지 못해 발송 지역(시군구) 좌표를 쓴 경우. */
	REGION,

	/** 좌표를 알 수 없다. 좌표 열이 비어 있고 반경 조회에서 빠진다. */
	NONE

}
