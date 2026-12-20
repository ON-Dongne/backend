package com.ondongne.alert.domain;

/**
 * 언어 모델이 원문에서 뽑은 값 그대로 (contracts/appearance-extraction.md "출력 스키마"). 아직 원문 대조를 거치지
 * 않았으므로 저장하지 않는다. 시드는 같은 모양의 값을 리소스 파일에서 읽는다.
 */
public record ExtractedAppearance(Integer heightCm, String bodyType, String top, String bottom, String shoes,
		String features) {

	public static ExtractedAppearance empty() {
		return new ExtractedAppearance(null, null, null, null, null, null);
	}

}
