package com.ondongne.admin.api.dto;

import java.time.OffsetDateTime;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.domain.UnverifiedReason;
import com.ondongne.common.config.TimeConfig;

/**
 * 출처 하나의 상태 (contracts/admin-sync.md 1절 {@code sources[]}, 3절 응답). 키·원본 응답·확인한 관리자 번호는 주지 않는다.
 */
public record SourceStateResponse(AlertSource source, boolean verified,
		UnverifiedReason unverifiedReason, OffsetDateTime verifiedAt,
		OffsetDateTime lastCallAt, SyncResult lastResult, OffsetDateTime lastSuccessAt, int consecutiveFailures,
		Health health) {

	/** 관제 화면 신호등. */
	public enum Health {

		OK, WARN, FAIL

	}

	public static SourceStateResponse of(SourceState state) {
		return new SourceStateResponse(state.getSource(), state.isVerified(), state.getUnverifiedReason(),
				TimeConfig.toKst(state.getVerifiedAt()), TimeConfig.toKst(state.getLastCallAt()), state.getLastResult(),
				TimeConfig.toKst(state.getLastSuccessAt()), state.getConsecutiveFailures(), health(state));
	}

	/** 연속 실패 0이면 {@code OK}, 1~2 {@code WARN}, 3 이상 또는 키 없음 {@code FAIL} (contracts/admin-sync.md 1절). */
	static Health health(SourceState state) {
		if (state.getConsecutiveFailures() >= 3 || state.getLastResult() == SyncResult.SKIPPED_NO_KEY
				|| state.getUnverifiedReason() == UnverifiedReason.KEY_PENDING) {
			return Health.FAIL;
		}
		return (state.getConsecutiveFailures() == 0) ? Health.OK : Health.WARN;
	}

}
