package com.ondongne.push.application;

import java.time.Duration;

import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

/**
 * 같은 곳에서 너무 많이 등록했다. 응답의 {@code Retry-After}에 남은 시간을 넣는다.
 */
public class TooManyRegistrationsException extends BusinessException {

	private final Duration retryAfter;

	public TooManyRegistrationsException(Duration retryAfter) {
		super(ErrorCode.TOO_MANY_REQUESTS);
		this.retryAfter = retryAfter;
	}

	public Duration retryAfter() {
		return this.retryAfter;
	}

}
