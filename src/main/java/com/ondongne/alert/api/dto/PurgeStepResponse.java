package com.ondongne.alert.api.dto;

import com.ondongne.alert.domain.ReleasePurgeStep;

/**
 * 해제 한 건의 도메인별 파기 결과 (005 contracts/admin-release.md 1장). 건수와 시도 횟수만 준다.
 */
public record PurgeStepResponse(String domain, String status, int deletedCount, int attempts) {

	public static PurgeStepResponse from(ReleasePurgeStep step) {
		return new PurgeStepResponse(step.getDomain().name(), step.getStatus().name(), step.getDeletedCount(),
				step.getAttempts());
	}

}
