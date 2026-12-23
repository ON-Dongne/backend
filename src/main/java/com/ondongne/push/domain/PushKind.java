package com.ondongne.push.domain;

/**
 * 보내는 알림의 종류. 순서는 먼저 보내는 순서다.
 */
public enum PushKind {

	/** 해제. 처음 알림을 지우고 해제 문구로 바꾼다. */
	RELEASED,

	/** 숨김. 처음 알림을 실종자 정보가 없는 문구로 바꾼다. */
	HIDDEN,

	/** 우리 동네에 경보가 떴다. */
	ALERT

}
