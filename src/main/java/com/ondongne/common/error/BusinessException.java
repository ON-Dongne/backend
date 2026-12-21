package com.ondongne.common.error;

import java.util.List;

/**
 * 서비스가 정해진 오류 코드로 응답을 끝낼 때 던진다. 메시지에 입력값을 넣지 않는다.
 */
public class BusinessException extends RuntimeException {

	private final ErrorCode errorCode;

	private final List<ErrorResponse.FieldError> fieldErrors;

	public BusinessException(ErrorCode errorCode) {
		this(errorCode, List.of());
	}

	public BusinessException(ErrorCode errorCode, List<ErrorResponse.FieldError> fieldErrors) {
		super(errorCode.name(), null, false, false);
		this.errorCode = errorCode;
		this.fieldErrors = List.copyOf(fieldErrors);
	}

	public static BusinessException invalidField(String field, ErrorResponse.Reason reason) {
		return new BusinessException(ErrorCode.INVALID_INPUT, List.of(new ErrorResponse.FieldError(field, reason)));
	}

	public ErrorCode errorCode() {
		return this.errorCode;
	}

	public List<ErrorResponse.FieldError> fieldErrors() {
		return this.fieldErrors;
	}

}
