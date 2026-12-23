package com.ondongne.push.domain;

import java.time.Duration;

/**
 * 알림 전달 서비스로 한 건을 보낸다. 자동 시험에서는 가짜로 바꾼다.
 */
public interface PushGateway {

	/** 예외를 던지지 않고 결과로 알린다. */
	Result send(Target target, Message message);

	/** 받을 휴대폰. 세 값 모두 로그에 남기지 않는다. */
	record Target(String endpoint, String p256dh, String auth) {

		@Override
		public String toString() {
			return "Target[***]";
		}

	}

	/**
	 * @param json 암호화하기 전의 알림 내용
	 * @param topic 전달 서비스가 앞 메시지를 바꿀 때 쓰는 뜻 없는 임의 글자
	 */
	record Message(byte[] json, Duration ttl, Urgency urgency, String topic) {

		@Override
		public String toString() {
			return "Message[***]";
		}

	}

	enum Urgency {

		NORMAL, HIGH

	}

	enum Outcome {

		/** 전달 서비스가 받았다(2xx). 휴대폰에 도착했다는 뜻은 아니다. */
		ACCEPTED,

		/** 더 받을 수 없는 휴대폰이다(404, 410). */
		GONE,

		/** 받지 않았다. 다시 보낸다. */
		REJECTED,

		/** 답을 못 받아 받았는지 모른다. 다시 보내되 받았을 수도 있다고 본다. */
		UNKNOWN

	}

	/**
	 * @param retryAfter 전달 서비스가 기다리라고 한 시간. 없으면 {@code null}
	 */
	record Result(Outcome outcome, Duration retryAfter) {

		public static Result of(Outcome outcome) {
			return new Result(outcome, null);
		}

	}

}
