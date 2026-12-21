package com.ondongne.alert.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 착의 원문 대조 사전 {@code appearance/lexicon.json} (contracts/appearance-extraction.md "사전 모양").
 *
 * <p>색과 품목 낱말을 찾고, 같은 묶음(동의어)의 낱말이 원문에 있는지 확인하며, 체형 표현을 단계로 맞춘다. 비교는
 * 모두 공백을 지운 문자열로 한다. 언어 모델을 부르지 않으므로 같은 입력에 늘 같은 결과가 나온다.
 */
@Component
public class Lexicon {

	static final String RESOURCE = "appearance/lexicon.json";

	private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0\\u3000]+");

	private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

	/** 색·품목 낱말. 긴 낱말부터 맞춰 보도록 길이 내림차순이다. */
	private final List<Term> terms;

	/** 체형 낱말. 긴 낱말부터 맞춰 본다. */
	private final List<Map.Entry<String, BodyTypeLevel>> bodyWords;

	public Lexicon() {
		this(read());
	}

	private Lexicon(LexiconFile file) {
		List<Term> collected = new ArrayList<>();
		for (ColorGroup color : file.colors()) {
			List<String> words = normalizeAll(color.words());
			words.forEach((word) -> collected.add(new Term(word, Kind.COLOR, color.key(), words, color.key())));
		}
		for (ItemGroup item : file.items()) {
			List<String> words = normalizeAll(item.words());
			words.forEach((word) -> collected.add(new Term(word, Kind.ITEM, item.key(), words, item.colorKey())));
		}
		collected.sort(Comparator.comparingInt((Term term) -> term.word().length()).reversed());
		this.terms = List.copyOf(collected);

		Map<String, BodyTypeLevel> body = new LinkedHashMap<>();
		for (BodyGroup group : file.bodyTypes()) {
			normalizeAll(group.words()).forEach((word) -> body.put(word, group.level()));
		}
		List<Map.Entry<String, BodyTypeLevel>> sorted = new ArrayList<>(body.entrySet());
		sorted.sort(Comparator.comparingInt((Map.Entry<String, BodyTypeLevel> e) -> e.getKey().length()).reversed());
		this.bodyWords = List.copyOf(sorted);
	}

	/**
	 * 스프링 없이(단위 테스트) 같은 사전을 읽는다.
	 */
	public static Lexicon fromClasspath() {
		return new Lexicon();
	}

	/**
	 * 비교용 문자열: 공백을 모두 지우고 영문은 소문자로 바꾼다.
	 */
	public static String normalize(String text) {
		return (text == null) ? "" : WHITESPACE.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
	}

	/**
	 * 정규화한 값에서 사전 낱말을 앞에서부터, 같은 자리에서는 가장 긴 것으로 찾는다.
	 */
	public List<Term> findTerms(String normalizedValue) {
		return match(normalizedValue).terms();
	}

	/**
	 * 정규화한 값에서 사전 낱말을 앞에서부터, 같은 자리에서는 가장 긴 것으로 찾고, 사전에 걸리지 않은 나머지 조각도 함께 돌려준다.
	 * 나머지 조각은 원문의 같은 구절에 있는지 대조해 "흰머리"에서 "흰 양말"이 통과하는 문제를 막는다.
	 */
	public MatchResult match(String normalizedValue) {
		List<Term> found = new ArrayList<>();
		List<String> residuals = new ArrayList<>();
		int residualStart = 0;
		int i = 0;
		while (i < normalizedValue.length()) {
			Term match = null;
			for (Term term : this.terms) {
				if (normalizedValue.startsWith(term.word(), i)) {
					match = term;
					break;
				}
			}
			if (match != null) {
				addResiduals(residuals, normalizedValue, residualStart, i);
				found.add(match);
				i += match.word().length();
				residualStart = i;
			}
			else {
				i++;
			}
		}
		addResiduals(residuals, normalizedValue, residualStart, normalizedValue.length());
		return new MatchResult(found, residuals);
	}

	private static void addResiduals(List<String> residuals, String text, int start, int end) {
		if (start >= end) {
			return;
		}
		for (String part : NON_WORD.split(text.substring(start, end))) {
			if (!part.isEmpty()) {
				residuals.add(part);
			}
		}
	}

	/**
	 * 체형 표현을 단계로 맞춘다. 사전에 없으면 {@code null}(미상)이다.
	 */
	public BodyTypeLevel bodyTypeLevel(String normalizedValue) {
		for (Map.Entry<String, BodyTypeLevel> entry : this.bodyWords) {
			if (normalizedValue.contains(entry.getKey())) {
				return entry.getValue();
			}
		}
		return null;
	}

	private static List<String> normalizeAll(List<String> words) {
		return words.stream().map(Lexicon::normalize).filter((word) -> !word.isEmpty()).distinct().toList();
	}

	private static LexiconFile read() {
		try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
			return JsonMapper.builder().build().readValue(in, LexiconFile.class);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("lexicon load failed", ex);
		}
	}

	public enum Kind {

		COLOR, ITEM

	}

	/**
	 * 사전 낱말 탐색 결과. {@code residuals}는 사전 낱말 사이에 남아 원문 같은 구절에서 다시 확인해야 하는 조각이다.
	 */
	public record MatchResult(List<Term> terms, List<String> residuals) {
	}

	/**
	 * 사전 낱말 하나.
	 * @param word 정규화한 낱말
	 * @param groupWords 같은 묶음(동의어)의 정규화한 낱말들
	 * @param colorKey 색이면 그 색 키, 품목이면 품목이 뜻하는 색(예: 청바지) 또는 {@code null}
	 */
	public record Term(String word, Kind kind, String groupKey, List<String> groupWords, String colorKey) {

		/**
		 * 같은 묶음의 낱말 중 하나라도 정규화한 원문에 있는지.
		 */
		public boolean presentIn(String normalizedRaw) {
			return this.groupWords.stream().anyMatch(normalizedRaw::contains);
		}

	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record LexiconFile(List<ColorGroup> colors, List<ItemGroup> items, List<BodyGroup> bodyTypes) {
	}

	record ColorGroup(String key, List<String> words) {
	}

	record ItemGroup(String key, List<String> words, String colorKey) {
	}

	record BodyGroup(BodyTypeLevel level, List<String> words) {
	}

}
