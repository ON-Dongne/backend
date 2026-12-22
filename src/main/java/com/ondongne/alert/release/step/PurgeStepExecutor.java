package com.ondongne.alert.release.step;

import com.ondongne.alert.domain.PurgeDomain;

/**
 * 도메인 하나의 원자료를 지우는 파기 단계 (005 contracts/domain-calls.md 1장 "단계 실행기 모양").
 *
 * <p>구현은 멱등이어야 한다. 같은 경보로 다시 불러도 오류 없이 0건을 돌려준다. 재시도와 확인 파기가 이를 전제로 한다.
 */
public interface PurgeStepExecutor {

	/** 이 실행기가 맡은 도메인. 도메인마다 실행기는 하나다. */
	PurgeDomain domain();

	/**
	 * 해제된 경보의 이 도메인 원자료를 지운다.
	 * @return 지운 건수와 {@code 이름=숫자} 꼴 내역
	 * @throws RuntimeException 실패하면 던진다. 단계 결과에는 예외의 짧은 클래스 이름만 남는다
	 */
	StepResult purge(long alertId);

}
