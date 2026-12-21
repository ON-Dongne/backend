package com.ondongne.alert.domain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-3 원문 대조 (FR-009, contracts/appearance-extraction.md). 언어 모델 없이 고정 입력으로 판정을 확인한다. 원문은
 * 모두 가상 인물의 것이다.
 */
@DisplayName("T-3 착의 원문 대조")
class AppearanceValidatorTest {

	private static AppearanceValidator validator;

	@BeforeAll
	static void setUp() {
		validator = new AppearanceValidator(Lexicon.fromClasspath());
	}

	private static ExtractedAppearance top(String top) {
		return new ExtractedAppearance(null, null, top, null, null, null);
	}

	@Nested
	@DisplayName("계약의 T-3 고정 사례")
	class ContractCases {

		@Test
		@DisplayName("띄어쓰기만 다르거나 동의어인 상의는 유지한다")
		void synonymTopIsKept() {
			ValidatedAppearance result = validator.validate("빨간색 후드 티셔츠", top("빨간 후드티"));

			assertThat(result.top()).isEqualTo("빨간 후드티");
			assertThat(result.topColorKey()).isEqualTo("red");
			assertThat(result.rejectedFields()).isEmpty();
		}

		@Test
		@DisplayName("원문에 없는 품목으로 바꾼 상의는 미상이 된다")
		void differentItemIsRejected() {
			ValidatedAppearance result = validator.validate("회색 점퍼", top("회색 코트"));

			assertThat(result.top()).isNull();
			assertThat(result.topColorKey()).isNull();
			assertThat(result.rejectedFields()).containsExactly("top");
		}

		@Test
		@DisplayName("근거 없는 하의만 미상이 되고 나머지는 유지한다")
		void onlyUnsupportedBottomIsRejected() {
			ExtractedAppearance extracted = new ExtractedAppearance(170, "마른 체형", "빨간 후드티", "청바지", "검정 운동화",
					null);

			ValidatedAppearance result = validator.validate("키 170cm 마른 체형, 빨간 후드티, 검정 운동화", extracted);

			assertThat(result.bottom()).isNull();
			assertThat(result.heightCm()).isEqualTo(170);
			assertThat(result.bodyTypeLevel()).isEqualTo(BodyTypeLevel.THIN);
			assertThat(result.top()).isEqualTo("빨간 후드티");
			assertThat(result.shoes()).isEqualTo("검정 운동화");
			assertThat(result.rejectedFields()).containsExactly("bottom");
		}

		@Test
		@DisplayName("원문에 없는 키는 미상이 된다")
		void unsupportedHeightIsRejected() {
			ExtractedAppearance extracted = new ExtractedAppearance(175, null, null, null, null, null);

			ValidatedAppearance result = validator.validate("170cm", extracted);

			assertThat(result.heightCm()).isNull();
			assertThat(result.rejectedFields()).containsExactly("heightCm");
		}

		@Test
		@DisplayName("사전에 없는 체형은 표현만 두고 단계는 미상이다")
		void unknownBodyTypeKeepsTextOnly() {
			ExtractedAppearance extracted = new ExtractedAppearance(null, "건장한", null, null, null, null);

			ValidatedAppearance result = validator.validate("건장한 체형", extracted);

			assertThat(result.bodyTypeText()).isEqualTo("건장한");
			assertThat(result.bodyTypeLevel()).isNull();
			assertThat(result.rejectedFields()).isEmpty();
		}

		@Test
		@DisplayName("특징은 근거 없는 낱말만 뺀다")
		void unsupportedFeatureWordIsDropped() {
			ExtractedAppearance extracted = new ExtractedAppearance(null, null, null, null, null, "안경, 모자");

			ValidatedAppearance result = validator.validate("안경 착용", extracted);

			assertThat(result.features()).isEqualTo("안경");
			assertThat(result.rejectedFields()).containsExactly("features");
		}

	}

	@Nested
	@DisplayName("색과 품목은 원문의 같은 구절 안에 있어야 한다")
	class SameClause {

		@Test
		@DisplayName("다른 구절의 색을 빌려 온 상의는 미상이 된다")
		void colorFromAnotherClauseIsRejected() {
			ValidatedAppearance result = validator.validate("검정 반소매, 남색 반바지, 흰머리", top("흰 반소매"));

			assertThat(result.top()).isNull();
			assertThat(result.topColorKey()).isNull();
			assertThat(result.rejectedFields()).containsExactly("top");
		}

		@Test
		@DisplayName("색과 품목이 쉼표로 갈린 상의는 미상이 된다")
		void colorAndItemSplitByCommaIsRejected() {
			ValidatedAppearance result = validator.validate("상의는 빨간색, 후드티 차림", top("빨간 후드티"));

			assertThat(result.top()).isNull();
			assertThat(result.rejectedFields()).containsExactly("top");
		}

		@Test
		@DisplayName("같은 구절에 있으면 마침표 뒤 구절이어도 유지한다")
		void sameClauseAfterPeriodIsKept() {
			ValidatedAppearance result = validator.validate("170cm. 검정 반소매", top("검정 반소매"));

			assertThat(result.top()).isEqualTo("검정 반소매");
			assertThat(result.topColorKey()).isEqualTo("black");
			assertThat(result.rejectedFields()).isEmpty();
		}

		@Test
		@DisplayName("한 글자 색만 겹치고 사전에 없는 명사가 같은 구절에 없으면 미상이 된다")
		void unindexedNounWithSharedSingleCharColorIsRejected() {
			ExtractedAppearance socks = new ExtractedAppearance(null, null, null, null, "흰 양말", null);
			ExtractedAppearance gloves = new ExtractedAppearance(null, null, null, null, null, "흰 장갑");

			ValidatedAppearance socksResult = validator.validate("검정 반소매, 흰머리", socks);
			ValidatedAppearance glovesResult = validator.validate("검정 반소매, 흰머리", gloves);

			assertThat(socksResult.shoes()).isNull();
			assertThat(socksResult.shoesColorKey()).isNull();
			assertThat(socksResult.rejectedFields()).containsExactly("shoes");
			assertThat(glovesResult.features()).isNull();
			assertThat(glovesResult.rejectedFields()).containsExactly("features");
		}

		@Test
		@DisplayName("사전에 없는 명사도 색과 같은 구절에 있으면 유지한다")
		void unindexedNounInSameClauseIsKept() {
			ExtractedAppearance socks = new ExtractedAppearance(null, null, null, null, "흰 양말", null);

			ValidatedAppearance result = validator.validate("검정 반소매, 흰색 양말 착용", socks);

			assertThat(result.shoes()).isEqualTo("흰 양말");
			assertThat(result.shoesColorKey()).isEqualTo("white");
			assertThat(result.rejectedFields()).isEmpty();
		}

	}

	@Nested
	@DisplayName("spec US4 시나리오")
	class Us4Scenarios {

		@Test
		@DisplayName("시나리오 2: 원문에 있는 항목은 모두 유지하고 없는 항목은 미상으로 둔다")
		void scenario2() {
			ExtractedAppearance extracted = new ExtractedAppearance(170, "마른", "빨간 후드티", null, "검정 운동화", null);

			ValidatedAppearance result = validator.validate("키 170cm 마른 체형, 빨간 후드티, 검정 운동화", extracted);

			assertThat(result.heightCm()).isEqualTo(170);
			assertThat(result.bodyTypeText()).isEqualTo("마른");
			assertThat(result.bodyTypeLevel()).isEqualTo(BodyTypeLevel.THIN);
			assertThat(result.top()).isEqualTo("빨간 후드티");
			assertThat(result.topColorKey()).isEqualTo("red");
			assertThat(result.shoes()).isEqualTo("검정 운동화");
			assertThat(result.shoesColorKey()).isEqualTo("black");
			assertThat(result.bottom()).isNull();
			assertThat(result.features()).isNull();
			assertThat(result.rejectedFields()).isEmpty();
		}

		@Test
		@DisplayName("시나리오 3: 원문에 하의 근거가 없으면 청바지는 미상이 된다")
		void scenario3() {
			ExtractedAppearance extracted = new ExtractedAppearance(null, null, null, "청바지", null, null);

			ValidatedAppearance result = validator.validate("키 170cm 마른 체형, 빨간 후드티, 검정 운동화", extracted);

			assertThat(result.bottom()).isNull();
			assertThat(result.bottomColorKey()).isNull();
			assertThat(result.rejectedFields()).containsExactly("bottom");
		}

	}

	@Nested
	@DisplayName("경계 사례")
	class EdgeCases {

		@Test
		@DisplayName("키 숫자는 원문 숫자의 일부와 맞아도 인정하지 않는다")
		void partialNumberIsRejected() {
			ExtractedAppearance extracted = new ExtractedAppearance(17, null, null, null, null, null);

			ValidatedAppearance result = validator.validate("170cm", extracted);

			assertThat(result.heightCm()).isNull();
			assertThat(result.rejectedFields()).containsExactly("heightCm");
		}

		@Test
		@DisplayName("시드 원문은 신발만 미상이고 나머지는 모두 유지한다")
		void seedMessage() {
			String raw = "[실종경보] 역삼공원 정문 인근에서 배회 중 실종된 김○○ 씨(남, 78세)를 찾습니다. "
					+ "170cm, 마른 체형, 검정 반소매, 남색 반바지, 흰머리. 보신 분은 112로 신고 바랍니다.";
			ExtractedAppearance extracted = new ExtractedAppearance(170, "마른 체형", "검정 반소매", "남색 반바지", null, "흰머리");

			ValidatedAppearance result = validator.validate(raw, extracted);

			assertThat(result.topColorKey()).isEqualTo("black");
			assertThat(result.bottom()).isEqualTo("남색 반바지");
			assertThat(result.bottomColorKey()).isEqualTo("navy");
			assertThat(result.shoes()).isNull();
			assertThat(result.features()).isEqualTo("흰머리");
			assertThat(result.rejectedFields()).isEmpty();
		}

		@Test
		@DisplayName("사전 낱말이 없는 값은 값 전체가 원문에 있어야 한다")
		void valueWithoutDictionaryWordNeedsExactText() {
			ExtractedAppearance kept = new ExtractedAppearance(null, null, null, null, null, "왼쪽 뺨 점");
			ExtractedAppearance dropped = new ExtractedAppearance(null, null, null, null, null, "오른쪽 뺨 점");

			assertThat(validator.validate("왼쪽 뺨에 점 없음, 왼쪽뺨점", kept).features()).isEqualTo("왼쪽 뺨 점");
			assertThat(validator.validate("왼쪽 뺨에 점 없음, 왼쪽뺨점", dropped).features()).isNull();
		}

		@Test
		@DisplayName("빈 문자열은 근거 없는 값이 아니라 미상으로 본다")
		void blankValueIsUnknown() {
			ValidatedAppearance result = validator.validate("회색 점퍼", top("  "));

			assertThat(result.top()).isNull();
			assertThat(result.rejectedFields()).isEmpty();
		}

	}

}
