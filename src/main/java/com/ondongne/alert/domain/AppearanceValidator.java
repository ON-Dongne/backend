package com.ondongne.alert.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * 언어 모델이 뽑은 착의를 저장 전에 원문과 대조한다 (FR-009, contracts/appearance-extraction.md "원문 대조 규칙"
 * 1~6번).
 *
 * <p>근거가 없는 항목은 {@code null}(미상)로 바꾸고 {@code rejectedFields}에 이름을 남긴다. 처음부터 비어 있던 항목은
 * 미상일 뿐 근거 없는 값이 아니므로 남기지 않는다. 열 길이를 넘는 값도 저장할 수 없으므로 미상으로 본다.
 */
@Component
public class AppearanceValidator {

	static final String HEIGHT = "heightCm";

	static final String BODY_TYPE = "bodyType";

	static final String TOP = "top";

	static final String BOTTOM = "bottom";

	static final String SHOES = "shoes";

	static final String FEATURES = "features";

	private static final int CLOTHING_MAX = 100;

	private static final int BODY_TYPE_MAX = 50;

	private static final int FEATURES_MAX = 200;

	private static final Pattern FEATURE_SEPARATOR = Pattern.compile("[,，、/]");

	private final Lexicon lexicon;

	public AppearanceValidator(Lexicon lexicon) {
		this.lexicon = lexicon;
	}

	public ValidatedAppearance validate(String rawMessage, ExtractedAppearance extracted) {
		String raw = Lexicon.normalize(rawMessage);
		List<String> rejected = new ArrayList<>();

		Integer height = checkHeight(raw, extracted.heightCm(), rejected);

		String bodyText = checkBodyType(raw, extracted.bodyType(), rejected);
		BodyTypeLevel bodyLevel = (bodyText != null) ? this.lexicon.bodyTypeLevel(Lexicon.normalize(bodyText)) : null;

		Clothing top = checkClothing(TOP, raw, extracted.top(), rejected);
		Clothing bottom = checkClothing(BOTTOM, raw, extracted.bottom(), rejected);
		Clothing shoes = checkClothing(SHOES, raw, extracted.shoes(), rejected);

		String features = checkFeatures(raw, extracted.features(), rejected);

		return new ValidatedAppearance(height, bodyText, bodyLevel, top.value(), top.colorKey(), bottom.value(),
				bottom.colorKey(), shoes.value(), shoes.colorKey(), features, rejected);
	}

	/** 규칙 3: 값의 숫자가 원문에 그대로 있어야 한다. 다른 숫자의 일부(170의 17)는 인정하지 않는다. */
	private Integer checkHeight(String raw, Integer heightCm, List<String> rejected) {
		if (heightCm == null) {
			return null;
		}
		boolean inRange = heightCm >= 50 && heightCm <= 250;
		if (inRange && Pattern.compile("(?<!\\d)" + heightCm + "(?!\\d)").matcher(raw).find()) {
			return heightCm;
		}
		rejected.add(HEIGHT);
		return null;
	}

	/** 규칙 4: 체형 표현이 원문에 있어야 한다. 단계 맞춤은 사전이 한다. */
	private String checkBodyType(String raw, String bodyType, List<String> rejected) {
		String value = trimToNull(bodyType);
		if (value == null) {
			return null;
		}
		if (value.length() <= BODY_TYPE_MAX && raw.contains(Lexicon.normalize(value))) {
			return value;
		}
		rejected.add(BODY_TYPE);
		return null;
	}

	/** 규칙 2: 상의·하의·신발. */
	private Clothing checkClothing(String field, String raw, String value, List<String> rejected) {
		String trimmed = trimToNull(value);
		if (trimmed == null) {
			return Clothing.UNKNOWN;
		}
		if (trimmed.length() <= CLOTHING_MAX) {
			List<Lexicon.Term> terms = this.lexicon.findTerms(Lexicon.normalize(trimmed));
			if (supported(raw, trimmed, terms)) {
				return new Clothing(trimmed, colorKey(terms));
			}
		}
		rejected.add(field);
		return Clothing.UNKNOWN;
	}

	/** 규칙 5: 쉼표로 나눈 낱말마다 규칙 2를 적용하고, 근거 없는 낱말만 뺀다. */
	private String checkFeatures(String raw, String features, List<String> rejected) {
		String trimmed = trimToNull(features);
		if (trimmed == null) {
			return null;
		}
		List<String> kept = new ArrayList<>();
		boolean dropped = false;
		for (String part : FEATURE_SEPARATOR.split(trimmed)) {
			String word = trimToNull(part);
			if (word == null) {
				continue;
			}
			if (supported(raw, word, this.lexicon.findTerms(Lexicon.normalize(word)))) {
				kept.add(word);
			}
			else {
				dropped = true;
			}
		}
		String joined = kept.isEmpty() ? null : String.join(", ", kept);
		if (joined != null && joined.length() > FEATURES_MAX) {
			joined = null;
			dropped = true;
		}
		if (dropped) {
			rejected.add(FEATURES);
		}
		return joined;
	}

	/**
	 * 사전 낱말을 찾았으면 그 낱말이 각각(같은 묶음 포함) 원문에 있어야 한다. 하나도 없으면 값 전체가 원문에 있어야
	 * 한다.
	 */
	private static boolean supported(String raw, String value, List<Lexicon.Term> terms) {
		if (terms.isEmpty()) {
			return raw.contains(Lexicon.normalize(value));
		}
		return terms.stream().allMatch((term) -> term.presentIn(raw));
	}

	/** 처음 나온 색 낱말의 색. 없으면 색을 뜻하는 품목(청바지)의 색. */
	private static String colorKey(List<Lexicon.Term> terms) {
		return terms.stream()
			.filter((term) -> term.kind() == Lexicon.Kind.COLOR)
			.map(Lexicon.Term::colorKey)
			.findFirst()
			.orElseGet(() -> terms.stream()
				.map(Lexicon.Term::colorKey)
				.filter((key) -> key != null)
				.findFirst()
				.orElse(null));
	}

	private static String trimToNull(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

	private record Clothing(String value, String colorKey) {

		static final Clothing UNKNOWN = new Clothing(null, null);

	}

}
