package com.ondongne.alert.domain;

/**
 * 사건 연결 방식 (data-model.md incidents.linked_by).
 */
public enum IncidentLinkType {

	/** 가린 이름·성별·나이·실종 날짜·지역이 모두 같아 자동으로 연결(FR-019). */
	AUTO,

	/** 관리자가 관제 화면에서 연결(FR-019a). */
	ADMIN

}
