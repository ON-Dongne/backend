package com.ondongne.alert.sync;

/**
 * 실명을 저장 전에 가린다 (data-model.md {@code missing_persons.name_masked}). 첫 글자만 남기고 나머지를 ○로 바꾼다
 * (김철수 → 김○○, 김수 → 김○). 이미 가린 이름은 그대로 나온다. 실명은 어디에도 저장하거나 남기지 않는다.
 */
public final class NameMasker {

	/** data-model.md {@code missing_persons.name_masked} 길이. */
	static final int MAX_LENGTH = 20;

	private NameMasker() {
	}

	/** @return 비었으면 {@code null} */
	public static String mask(String name) {
		if (name == null) {
			return null;
		}
		String trimmed = name.strip().replaceAll("\\s+", "");
		if (trimmed.isEmpty()) {
			return null;
		}
		int length = Math.min(trimmed.codePointCount(0, trimmed.length()), MAX_LENGTH);
		int firstEnd = trimmed.offsetByCodePoints(0, 1);
		return trimmed.substring(0, firstEnd) + "○".repeat(length - 1);
	}

}
