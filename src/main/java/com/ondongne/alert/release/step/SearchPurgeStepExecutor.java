package com.ondongne.alert.release.step;

import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.application.SearchPurgeService.PurgeResult;

import org.springframework.stereotype.Component;

/**
 * {@code SEARCH} 단계 (005 T027, contracts/domain-calls.md 1장). 002 {@link SearchPurgeService#purgeByAlertId}를 부른다.
 * 건수는 지운 위치 기록과 파기 처리한 수색 세션의 합이고, 강제 종료한 진행 중 세션 수는 내역에만 남긴다.
 */
@Component
public class SearchPurgeStepExecutor implements PurgeStepExecutor {

	private final SearchPurgeService purgeService;

	public SearchPurgeStepExecutor(SearchPurgeService purgeService) {
		this.purgeService = purgeService;
	}

	@Override
	public PurgeDomain domain() {
		return PurgeDomain.SEARCH;
	}

	@Override
	public StepResult purge(long alertId) {
		PurgeResult result = this.purgeService.purgeByAlertId(alertId);
		return new StepResult(result.deletedTrackPoints() + result.purgedSessions(),
				"trackPoints=" + result.deletedTrackPoints() + ",sessions=" + result.purgedSessions()
						+ ",closedActive=" + result.closedActiveSessions());
	}

}
