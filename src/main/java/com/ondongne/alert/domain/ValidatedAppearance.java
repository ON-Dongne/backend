package com.ondongne.alert.domain;

import java.util.List;

/**
 * 원문 대조를 통과한 착의 (data-model.md {@code appearances}). 근거가 없는 항목은 {@code null}이고, 그 이름이
 * {@link #rejectedFields()}에 들어 있다.
 */
public record ValidatedAppearance(Integer heightCm, String bodyTypeText, BodyTypeLevel bodyTypeLevel, String top,
		String topColorKey, String bottom, String bottomColorKey, String shoes, String shoesColorKey, String features,
		List<String> rejectedFields) {

	public ValidatedAppearance {
		rejectedFields = List.copyOf(rejectedFields);
	}

}
