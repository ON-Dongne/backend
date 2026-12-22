package com.ondongne.alert.sync.infra;

/**
 * 출처가 HTTP 200으로 답했지만 결과 코드가 정상이 아니다 (contracts/public-sources.md 1·2절). 예를 들어 안전Dream의
 * {@code 80}(일일 조회 건수 초과), {@code 99}(필수항목 누락), 긴급재난문자 게이트웨이의 XML 오류 코드. 수집기는 이 예외를
 * 결과 코드와 함께 기록하고(한도 초과는 {@code RATE_LIMITED}, 그 밖은 {@code HTTP_ERROR})
 * 누락을 세지 않는다. 메시지에 키나 응답 본문을 넣지 않는다.
 */
public class SourceErrorException extends RuntimeException {

	private final String code;

	public SourceErrorException(String code) {
		super("source returned result code " + code);
		this.code = code;
	}

	public String code() {
		return this.code;
	}

}
