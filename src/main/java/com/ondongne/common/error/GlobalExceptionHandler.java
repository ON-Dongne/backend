package com.ondongne.common.error;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 모든 오류를 {@link ErrorResponse} 형식으로 바꾼다 (contracts/common.md).
 *
 * <p>응답과 로그에는 입력값, 예외 메시지, 스택 트레이스를 넣지 않는다 (research 1-8, FR-025). 예외 메시지에는
 * 변환에 실패한 값(좌표, 원문)이 섞일 수 있어서 로그에도 예외 종류 이름만 남긴다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	private static final Set<String> REQUIRED_CODES = Set.of("NotNull", "NotBlank", "NotEmpty");

	private static final Set<String> RANGE_CODES = Set.of("Size", "Length", "Min", "Max", "DecimalMin", "DecimalMax",
			"Range", "Positive", "PositiveOrZero", "Negative", "NegativeOrZero", "Past", "PastOrPresent", "Future",
			"FutureOrPresent");

	@ExceptionHandler(BusinessException.class)
	public ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
		ErrorCode code = ex.errorCode();
		ErrorResponse body = (code == ErrorCode.INVALID_INPUT) ? ErrorResponse.invalidInput(ex.fieldErrors())
				: ErrorResponse.of(code);
		return ResponseEntity.status(code.status()).body(body);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
		log.error("unhandled exception type={}", ex.getClass().getName());
		return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status()).body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR));
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ErrorResponse.FieldError> errors = new ArrayList<>();
		ex.getBindingResult().getFieldErrors().forEach((error) -> errors.add(fieldError(error.getField(), error)));
		ex.getBindingResult().getGlobalErrors().forEach((error) -> errors.add(fieldError(error.getObjectName(), error)));
		return invalid(errors);
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ErrorResponse.FieldError> errors = new ArrayList<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			if (result instanceof ParameterErrors parameterErrors) {
				parameterErrors.getFieldErrors().forEach((error) -> errors.add(fieldError(error.getField(), error)));
				continue;
			}
			String name = parameterName(result);
			result.getResolvableErrors().forEach((error) -> errors.add(fieldError(name, error)));
		}
		return invalid(errors);
	}

	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		String field = (ex instanceof MethodArgumentTypeMismatchException mismatch) ? mismatch.getName()
				: ex.getPropertyName();
		return invalid(List.of(new ErrorResponse.FieldError(field, ErrorResponse.Reason.INVALID_FORMAT)));
	}

	@Override
	protected ResponseEntity<Object> handleMissingServletRequestParameter(MissingServletRequestParameterException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return invalid(List.of(new ErrorResponse.FieldError(ex.getParameterName(), ErrorResponse.Reason.REQUIRED)));
	}

	@Override
	protected ResponseEntity<Object> handleMissingServletRequestPart(MissingServletRequestPartException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return invalid(List.of(new ErrorResponse.FieldError(ex.getRequestPartName(), ErrorResponse.Reason.REQUIRED)));
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return invalid(List.of());
	}

	@Override
	protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return respond(ErrorCode.PAYLOAD_TOO_LARGE);
	}

	/**
	 * 위에서 따로 다루지 않은 Spring MVC 오류(없는 경로, 지원하지 않는 메서드 등)를 같은 형식으로 바꾼다.
	 */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		ErrorCode code = codeFor(statusCode);
		ErrorResponse error = new ErrorResponse(statusCode.value(), code.name(), code.message(), null);
		return ResponseEntity.status(statusCode).headers(headers).body(error);
	}

	private static ErrorCode codeFor(HttpStatusCode status) {
		HttpStatus resolved = HttpStatus.resolve(status.value());
		if (resolved == null) {
			return status.is4xxClientError() ? ErrorCode.INVALID_INPUT : ErrorCode.INTERNAL_ERROR;
		}
		return switch (resolved) {
			case UNAUTHORIZED -> ErrorCode.UNAUTHORIZED;
			case FORBIDDEN -> ErrorCode.FORBIDDEN;
			case NOT_FOUND -> ErrorCode.NOT_FOUND;
			case METHOD_NOT_ALLOWED -> ErrorCode.METHOD_NOT_ALLOWED;
			case CONTENT_TOO_LARGE -> ErrorCode.PAYLOAD_TOO_LARGE;
			default -> resolved.is4xxClientError() ? ErrorCode.INVALID_INPUT : ErrorCode.INTERNAL_ERROR;
		};
	}

	private static ResponseEntity<Object> invalid(List<ErrorResponse.FieldError> errors) {
		return ResponseEntity.status(ErrorCode.INVALID_INPUT.status()).body(ErrorResponse.invalidInput(errors));
	}

	private static ResponseEntity<Object> respond(ErrorCode code) {
		return ResponseEntity.status(code.status()).body(ErrorResponse.of(code));
	}

	private static ErrorResponse.FieldError fieldError(String field, MessageSourceResolvable error) {
		return new ErrorResponse.FieldError(field, reasonFor(error));
	}

	/**
	 * 제약 이름(오류 코드의 마지막 항목, 예: {@code NotNull})을 계약의 {@code reason}으로 바꾼다.
	 */
	static ErrorResponse.Reason reasonFor(MessageSourceResolvable error) {
		String[] codes = error.getCodes();
		String constraint = (codes == null || codes.length == 0) ? "" : codes[codes.length - 1];
		if (REQUIRED_CODES.contains(constraint)) {
			return ErrorResponse.Reason.REQUIRED;
		}
		if (RANGE_CODES.contains(constraint)) {
			return ErrorResponse.Reason.OUT_OF_RANGE;
		}
		return ErrorResponse.Reason.INVALID_FORMAT;
	}

	private static String parameterName(ParameterValidationResult result) {
		RequestParam requestParam = result.getMethodParameter().getParameterAnnotation(RequestParam.class);
		if (requestParam != null && !requestParam.name().isEmpty()) {
			return requestParam.name();
		}
		RequestPart requestPart = result.getMethodParameter().getParameterAnnotation(RequestPart.class);
		if (requestPart != null && !requestPart.name().isEmpty()) {
			return requestPart.name();
		}
		return result.getMethodParameter().getParameterName();
	}

}
