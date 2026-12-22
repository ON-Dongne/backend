package com.ondongne.alert.domain;

import java.util.List;

/**
 * 원문 대조를 통과한 실종자 기본 정보 (003 contracts/appearance-extraction-delta.md 2절). 근거가 없는 항목은
 * {@code null}이고 그 이름이 {@link #rejectedFields()}에 들어 있다. 이름은 가린 값이다.
 */
public record ValidatedPerson(String lastSeenPlace, String nameMasked, Gender gender, Integer age,
		List<String> rejectedFields) {

	public static final ValidatedPerson EMPTY = new ValidatedPerson(null, null, null, null, List.of());

	public ValidatedPerson {
		rejectedFields = List.copyOf(rejectedFields);
	}

}
