package com.ondongne.push.domain;

import java.time.OffsetDateTime;

/**
 * 이미 알린 경보인지와 대수 (007 data-model.md 2장). 휴대폰을 가리키는 값이 없어 해제 뒤에도 남긴다.
 *
 * @param firstSeenAt 공개된 것을 처음 본 시각
 * @param targetedAt 받을 휴대폰을 고른 시각. 채워지면 다시 고르지 않는다
 */
public record PushAlert(long alertId, boolean test, OffsetDateTime firstSeenAt, OffsetDateTime targetedAt,
		int sentCount, int failedCount, int releasedSentCount, int releasedFailedCount) {
}
