package com.ondongne.alert.domain;

/**
 * 언어 모델이 원문에서 뽑은 값 그대로 (contracts/appearance-extraction.md "출력 스키마"). 아직 원문 대조를 거치지
 * 않았으므로 저장하지 않는다. 시드는 같은 모양의 값을 리소스 파일에서 읽는다.
 *
 * <p>003 수집 경보는 장소·가린 이름·성별·나이도 함께 뽑는다(003 contracts/appearance-extraction-delta.md 1절).
 * {@code gender}는 {@code "M"}, {@code "F"}, {@code null} 중 하나다. 001 착의만 뽑을 때는 네 항목이 {@code null}이다.
 */
public record ExtractedAppearance(Integer heightCm, String bodyType, String top, String bottom, String shoes,
		String features, String lastSeenPlace, String nameMasked, String gender, Integer age) {

	/** 001 착의 여섯 항목만 있는 값. */
	public ExtractedAppearance(Integer heightCm, String bodyType, String top, String bottom, String shoes,
			String features) {
		this(heightCm, bodyType, top, bottom, shoes, features, null, null, null, null);
	}

	public static ExtractedAppearance empty() {
		return new ExtractedAppearance(null, null, null, null, null, null);
	}

}
