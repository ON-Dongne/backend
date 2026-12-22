package com.ondongne.alert.release.step;

/**
 * 파기 단계 한 번의 결과 (005 contracts/domain-calls.md 1장). {@code deletedCount}는 결과 건수를 모두 더한 값이고,
 * {@code detail}은 {@code 이름=숫자}를 쉼표로 이은 내역이다(예: {@code trackPoints=12,sessions=2}). 이름, 원문, 좌표,
 * 경로 같은 값은 넣지 않는다(FR-019).
 */
public record StepResult(int deletedCount, String detail) {

	public StepResult {
		if (deletedCount < 0) {
			throw new IllegalArgumentException("지운 건수는 음수일 수 없다");
		}
	}

	/** 지운 것이 없을 때. */
	public static StepResult empty() {
		return new StepResult(0, null);
	}

}
