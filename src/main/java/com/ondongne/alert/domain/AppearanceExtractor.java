package com.ondongne.alert.domain;

import java.util.Optional;

/**
 * 경보 원문에서 착의 여섯 항목을 뽑는다 (contracts/appearance-extraction.md). 결과는 원문 대조를 거치기 전 값이라
 * 그대로 저장하지 않는다.
 */
public interface AppearanceExtractor {

	/**
	 * @param rawMessage 경보 원문. 이름·나이 같은 기본 정보는 넘기지 않는다
	 * @return 추출에 실패했으면(시간 초과, 비정상 응답, 스키마 불일치) 비어 있다. 예외를 던지지 않는다
	 */
	Optional<ExtractedAppearance> extract(String rawMessage);

	/**
	 * 003 수집 경보용. 착의와 함께 장소·가린 이름·성별·나이도 뽑는다(003 contracts/appearance-extraction-delta.md 1절).
	 * 기본 구현은 착의만 뽑는다.
	 */
	default Optional<ExtractedAppearance> extractWithPerson(String rawMessage) {
		return extract(rawMessage);
	}

	/** 추출에 쓰는 모델 ID (data-model.md {@code appearances.model}). */
	String model();

}
