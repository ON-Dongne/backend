package com.ondongne.alert.domain;

/**
 * 해제 한 건의 파기 상태 (005 data-model.md {@code alert_releases.purge_status}, 3장 상태 전이).
 *
 * <p>화면 문구(data-model.md 4장):
 * <ul>
 * <li>{@link #IN_PROGRESS}: 파기 진행 중</li>
 * <li>{@link #VERIFYING}: 파기 확인 중</li>
 * <li>{@link #RETRY_NEEDED}: 파기 재시도 필요(남은 도메인 표시)</li>
 * <li>{@link #COMPLETED}: 해제 완료</li>
 * </ul>
 */
public enum PurgeStatus {

	/** 해제를 확정했고 첫 파기를 진행 중이다. */
	IN_PROGRESS,

	/** 모든 단계가 끝났고 확인 파기를 기다리거나 진행 중이다. */
	VERIFYING,

	/** 한 단계 이상 실패해 재시도를 기다린다. */
	RETRY_NEEDED,

	/** 확인 파기까지 끝났다. 더 바뀌지 않는다. */
	COMPLETED;

	/** 관리자의 다시 시도를 받는 상태인지. {@link #COMPLETED}만 받지 않는다. */
	public boolean isRetryable() {
		return this != COMPLETED;
	}

}
