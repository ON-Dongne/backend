package com.ondongne.alert.domain;

/**
 * 경보 공개 여부 (data-model.md alerts.visibility). {@link AlertStatus}와 따로 두며, 해제({@code RELEASED})는 이 값과 상관없다.
 */
public enum AlertVisibility {

	/** 시민 목록·상세에 보이고 새 수색 참여를 받는다. */
	PUBLIC,

	/** 출처 미검증. 시민 쪽에서는 없는 경보와 같다(FR-005a). */
	PENDING_REVIEW,

	/** 안전Dream 정상 조회에서 2회 연속 빠짐. 상세는 보이고 새 수색 참여만 막는다(FR-018a). */
	HIDDEN_MISSING,

	/** 출처가 준 표시 기한이 지남. 상세는 보이고 새 수색 참여만 막는다(FR-018a). */
	HIDDEN_EXPIRED;

	/** 시민 상세가 200인 값. */
	public boolean isCitizenVisible() {
		return this != PENDING_REVIEW;
	}

	/** 새 수색 참여를 받는 값. */
	public boolean isJoinable() {
		return this == PUBLIC;
	}

}
