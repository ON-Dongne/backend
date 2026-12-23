package com.ondongne.push.domain;

/**
 * 지금 보낼 한 건과 받을 휴대폰 (007 data-model.md 3장).
 *
 * @param topic 전달 서비스가 앞 메시지를 바꿀 때 쓰는 임의 글자
 * @param withPerson 실종자 정보를 담아 보내는 휴대폰인지
 * @param reached 경보 알림을 전달 서비스가 받았는지
 * @param attempts 지금 보낼 것을 시도한 횟수
 * @param test TEST 경보인지
 */
public record PushDelivery(PushDevice device, long alertId, String topic, boolean withPerson, Reached reached,
		PushKind pending, int attempts, boolean test) {

	public enum Reached {

		NO,

		/** 응답을 못 받아 모른다. 해제하면 해제 알림을 보낸다. */
		MAYBE,

		YES

	}

}
