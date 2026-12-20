package com.ondongne.common.error;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 공통 오류 본문 {@code { status, code, message, fieldErrors? }}.
 * {@code fieldErrors}는 {@code 400 INVALID_INPUT}에서만 채우고, 그 밖에는 응답에서 뺀다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(int status, String code, String message, List<FieldError> fieldErrors) {

	public static ErrorResponse of(ErrorCode errorCode) {
		return new ErrorResponse(errorCode.status().value(), errorCode.name(), errorCode.message(), null);
	}

	public static ErrorResponse invalidInput(List<FieldError> fieldErrors) {
		ErrorCode code = ErrorCode.INVALID_INPUT;
		return new ErrorResponse(code.status().value(), code.name(), code.message(),
				fieldErrors.isEmpty() ? null : List.copyOf(fieldErrors));
	}

	/**
	 * 입력 항목별 오류. 값은 담지 않고 항목 이름과 이유만 준다.
	 */
	public record FieldError(String field, Reason reason) {
	}

	public enum Reason {

		REQUIRED, INVALID_FORMAT, OUT_OF_RANGE, TOO_LARGE, UNSUPPORTED_TYPE

	}

}
