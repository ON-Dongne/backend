package com.ondongne.alert.domain;

/**
 * 호출 한 번에서 센 건수 (data-model.md sync_calls의 건수 열 7개). 모두 0 이상이다.
 */
public record SyncCounts(int received, int matched, int created, int updated, int skippedReleased, int missed,
		int skippedInvalid) {

	public static final SyncCounts NONE = new SyncCounts(0, 0, 0, 0, 0, 0, 0);

	public SyncCounts {
		if (received < 0 || matched < 0 || created < 0 || updated < 0 || skippedReleased < 0 || missed < 0
				|| skippedInvalid < 0) {
			throw new IllegalArgumentException("건수는 0 이상이다");
		}
	}

}
