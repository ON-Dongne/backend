package com.ondongne.alert.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * 언어 모델이 뽑은 착의를 저장 전에 원문과 대조한다 (FR-009, contracts/appearance-extraction.md "원문 대조 규칙"
 * 1~6번). 색과 품목은 원문의 같은 구절 안에 함께 있어야 근거로 인정한다.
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

	/** 원문을 구절로 나누는 기준: 쉼표, 마침표, 줄바꿈 (FR-009). */
	private static final Pattern CLAUSE_SEPARATOR = Pattern.compile("[,，.。\\r\\n]+");

	private final Lexicon lexicon;

	public AppearanceValidator(Lexicon lexicon) {
		this.lexicon = lexicon;
	}

	static final String LAST_SEEN_PLACE = "lastSeenPlace";

	static final String NAME_MASKED = "nameMasked";

	static final String GENDER = "gender";

	static final String AGE = "age";

	/** data-model.md {@code missing_persons.name_masked} 길이. */
	private static final int NAME_MAX = 20;

	/** data-model.md {@code alerts.last_seen_addr} 길이. */
	private static final int PLACE_MAX = 200;

	/**
	 * 003 수집 경보의 장소·가린 이름·성별·나이를 원문과 대조한다 (003 contracts/appearance-extraction-delta.md 2절). 원문에
	 * 근거가 없으면 {@code null}로 두고 이름을 남긴다. 이름은 첫 글자만 남기고 가린다.
	 */
	public ValidatedPerson validatePerson(String rawMessage, ExtractedAppearance extracted) {
		if (rawMessage == null) {
			return ValidatedPerson.EMPTY;
		}
		String compact = rawMessage.replaceAll("\\s+", "");
		List<String> rejected = new ArrayList<>();
		String place = trimToNull(extracted.lastSeenPlace());
		if (place != null && (place.length() > PLACE_MAX || !compact.contains(place.replaceAll("\\s+", "")))) {
			rejected.add(LAST_SEEN_PLACE);
			place = null;
		}
		String name = trimToNull(extracted.nameMasked());
		String masked = null;
		if (name != null) {
			String first = name.substring(0, name.offsetByCodePoints(0, 1));
			if (compact.contains(first)) {
				masked = mask(name);
			}
			else {
				rejected.add(NAME_MASKED);
			}
		}
		Gender gender = checkGender(rawMessage, extracted.gender(), rejected);
		Integer age = checkAge(rawMessage, extracted.age(), rejected);
		return new ValidatedPerson(place, masked, gender, age, rejected);
	}

	private static Gender checkGender(String raw, String value, List<String> rejected) {
		String trimmed = trimToNull(value);
		if (trimmed == null) {
			return null;
		}
		if ("M".equals(trimmed) && raw.contains("남")) {
			return Gender.M;
		}
		if ("F".equals(trimmed) && raw.contains("여")) {
			return Gender.F;
		}
		rejected.add(GENDER);
		return null;
	}

	private static Integer checkAge(String raw, Integer age, List<String> rejected) {
		if (age == null) {
			return null;
		}
		if (age >= 0 && age <= 120 && Pattern.compile("(?<!\\d)" + age + "\\s*(세|살)").matcher(raw).find()) {
			return age;
		}
		rejected.add(AGE);
		return null;
	}

	/** 첫 글자만 남기고 ○로 가린다. 이미 가린 이름은 그대로다. */
	private static String mask(String name) {
		String compact = name.replaceAll("\\s+", "");
		int length = Math.min(compact.codePointCount(0, compact.length()), NAME_MAX);
		return compact.substring(0, compact.offsetByCodePoints(0, 1)) + "○".repeat(length - 1);
	}

	public ValidatedAppearance validate(String rawMessage, ExtractedAppearance extracted) {
		String raw = Lexicon.normalize(rawMessage);
		List<String> clauses = clauses(rawMessage);
		List<String> rejected = new ArrayList<>();

		Integer height = checkHeight(raw, extracted.heightCm(), rejected);

		String bodyText = checkBodyType(raw, extracted.bodyType(), rejected);
		BodyTypeLevel bodyLevel = (bodyText != null) ? this.lexicon.bodyTypeLevel(Lexicon.normalize(bodyText)) : null;

		Clothing top = checkClothing(TOP, raw, clauses, extracted.top(), rejected);
		Clothing bottom = checkClothing(BOTTOM, raw, clauses, extracted.bottom(), rejected);
		Clothing shoes = checkClothing(SHOES, raw, clauses, extracted.shoes(), rejected);

		String features = checkFeatures(raw, clauses, extracted.features(), rejected);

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
	private Clothing checkClothing(String field, String raw, List<String> clauses, String value,
			List<String> rejected) {
		String trimmed = trimToNull(value);
		if (trimmed == null) {
			return Clothing.UNKNOWN;
		}
		if (trimmed.length() <= CLOTHING_MAX) {
			Lexicon.MatchResult match = this.lexicon.match(Lexicon.normalize(trimmed));
			if (supported(raw, clauses, trimmed, match)) {
				return new Clothing(trimmed, colorKey(match.terms()));
			}
		}
		rejected.add(field);
		return Clothing.UNKNOWN;
	}

	/** 규칙 5: 쉼표로 나눈 낱말마다 규칙 2를 적용하고, 근거 없는 낱말만 뺀다. */
	private String checkFeatures(String raw, List<String> clauses, String features, List<String> rejected) {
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
			if (supported(raw, clauses, word, this.lexicon.match(Lexicon.normalize(word)))) {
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
	 * 사전 낱말을 찾았으면 그 낱말(같은 묶음 포함)과 사전에 없는 나머지 조각이 모두 원문의 같은 구절 안에 있어야 한다.
	 * 예를 들어 원문 "검정 반소매, 흰머리"에서 "흰 반소매"는 "흰"과 "반소매"가 다른 구절에 있고, "흰 양말"은 나머지 조각
	 * "양말"이 같은 구절에 없으므로 근거가 없다. 사전 낱말이 하나도 없으면 값 전체가 원문에 있어야 한다.
	 */
	private static boolean supported(String raw, List<String> clauses, String value, Lexicon.MatchResult match) {
		if (match.terms().isEmpty()) {
			return raw.contains(Lexicon.normalize(value));
		}
		return clauses.stream()
			.anyMatch((clause) -> match.terms().stream().allMatch((term) -> term.presentIn(clause))
					&& match.residuals().stream().allMatch(clause::contains));
	}

	/** 원문을 쉼표·마침표·줄바꿈으로 나누고 각 구절을 정규화한다. 빈 구절은 버린다. */
	private static List<String> clauses(String rawMessage) {
		if (rawMessage == null) {
			return List.of();
		}
		return CLAUSE_SEPARATOR.splitAsStream(rawMessage)
			.map(Lexicon::normalize)
			.filter((clause) -> !clause.isEmpty())
			.toList();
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
