package com.ondongne.alert.release.step;

import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchDensityPurgeService.DensityPurgeResult;

import org.springframework.stereotype.Component;

/**
 * {@code DENSITY} 단계 (005 T028, contracts/domain-calls.md 1장). 004 {@link SearchDensityPurgeService#purgeByAlertId}로
 * 밀집도 방문 기록, 격자 집계, 길 조각별 발길(008), 시연용 합성 경로를 지운다.
 */
@Component
public class DensityPurgeStepExecutor implements PurgeStepExecutor {

	private final SearchDensityPurgeService purgeService;

	public DensityPurgeStepExecutor(SearchDensityPurgeService purgeService) {
		this.purgeService = purgeService;
	}

	@Override
	public PurgeDomain domain() {
		return PurgeDomain.DENSITY;
	}

	@Override
	public StepResult purge(long alertId) {
		DensityPurgeResult result = this.purgeService.purgeByAlertId(alertId);
		return new StepResult(result.total(),
				"visits=" + result.deletedVisits() + ",cells=" + result.deletedCells() + ",syntheticPoints="
						+ result.deletedSyntheticPoints() + ",syntheticSessions=" + result.deletedSyntheticSessions()
						+ ",roadVisits=" + result.deletedRoadVisits());
	}

}
