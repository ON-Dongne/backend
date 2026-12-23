package com.ondongne.common.error;

import org.springframework.http.HttpStatus;

/**
 * 화면이 분기에 쓰는 고정 오류 코드. 목록과 의미는 specs/001-alert-appearance/contracts/common.md를 따른다.
 * 메시지는 사용자에게 그대로 보여 줄 수 있는 문장이며 입력값·좌표·내부 예외 문구를 넣지 않는다.
 */
public enum ErrorCode {

	INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
	UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
	KAKAO_AUTH_FAILED(HttpStatus.UNAUTHORIZED, "카카오 로그인에 실패했습니다. 다시 시도해 주세요."),
	FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
	DEMO_LOGIN_DISABLED(HttpStatus.FORBIDDEN, "시험용 로그인이 비활성화되어 있습니다."),
	ALERT_NOT_FOUND(HttpStatus.NOT_FOUND, "종료되었거나 없는 경보입니다."),
	SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "수색 세션을 찾을 수 없습니다."),
	/** 없는 API 경로. 경보의 404와 섞지 않으려고 따로 둔다. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없습니다."),
	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식입니다."),
	SEED_ALREADY_ACTIVE(HttpStatus.CONFLICT, "진행 중인 시드 경보가 이미 있습니다."),
	ALREADY_SEARCHING(HttpStatus.CONFLICT, "이미 다른 경보를 수색 중입니다."),
	SESSION_ENDED(HttpStatus.CONFLICT, "이미 종료된 수색입니다."),
	ALERT_RELEASED(HttpStatus.CONFLICT, "종료되었거나 해제된 경보입니다."),
	ALERT_NOT_JOINABLE(HttpStatus.CONFLICT, "현재 새 참여를 받지 않는 경보입니다."),
	SOURCE_ALREADY_VERIFIED(HttpStatus.CONFLICT, "이미 검증된 출처입니다."),
	EXTRACTION_PENDING(HttpStatus.CONFLICT, "착의 추출이 끝난 뒤 변환을 확인해 주세요."),
	INVALID_LINK(HttpStatus.BAD_REQUEST, "출처가 서로 다른 진행 중 수집 경보 두 개만 연결할 수 있습니다."),
	ALREADY_LINKED(HttpStatus.CONFLICT, "이미 다른 사건에 연결된 경보입니다."),
	/** 005: 파기까지 끝난 해제는 다시 시도할 수 없다(contracts/admin-release.md 4장). */
	RELEASE_ALREADY_COMPLETED(HttpStatus.CONFLICT, "이미 파기까지 끝난 해제입니다."),
	SYNTHETIC_NOT_ALLOWED_FOR_REAL_ALERT(HttpStatus.CONFLICT, "실제 경보에는 합성 참여자 경로를 투입할 수 없습니다."),
	REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "제보를 찾을 수 없습니다."),
	UNSUPPORTED_PHOTO_FORMAT(HttpStatus.BAD_REQUEST, "지원하지 않는 사진 형식입니다. (jpg, png, webp만 가능)"),
	PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "업로드할 수 있는 크기를 넘었습니다."),
	PUSH_SERVICE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "이 브라우저에서는 알림을 받을 수 없습니다."),
	REGION_NOT_FOUND(HttpStatus.BAD_REQUEST, "동네를 찾을 수 없습니다. 다시 골라 주세요."),
	TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),
	PUSH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "지금은 알림을 켤 수 없습니다. 잠시 후 다시 시도해 주세요."),
	PUSH_DEVICE_NOT_FOUND(HttpStatus.NOT_FOUND, "이 휴대폰에서 먼저 알림을 켜 주세요."),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "잠시 후 다시 시도해 주세요.");

	private final HttpStatus status;

	private final String message;

	ErrorCode(HttpStatus status, String message) {
		this.status = status;
		this.message = message;
	}

	public HttpStatus status() {
		return this.status;
	}

	public String message() {
		return this.message;
	}

}
