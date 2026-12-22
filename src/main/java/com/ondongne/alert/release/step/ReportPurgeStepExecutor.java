package com.ondongne.alert.release.step;

import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.report.application.ReportPurgeService;
import com.ondongne.report.application.ReportPurgeService.ReportPurgeResult;

import org.springframework.stereotype.Component;

/**
 * {@code REPORT} 단계 (005 T029, contracts/domain-calls.md 1장). 004 {@link ReportPurgeService#purgeByAlertId}로 제보 행과
 * 제보 사진 파일을 지운다.
 */
@Component
public class ReportPurgeStepExecutor implements PurgeStepExecutor {

	private final ReportPurgeService purgeService;

	public ReportPurgeStepExecutor(ReportPurgeService purgeService) {
		this.purgeService = purgeService;
	}

	@Override
	public PurgeDomain domain() {
		return PurgeDomain.REPORT;
	}

	@Override
	public StepResult purge(long alertId) {
		ReportPurgeResult result = this.purgeService.purgeByAlertId(alertId);
		return new StepResult(result.deletedReports() + result.deletedPhotoFiles(),
				"reports=" + result.deletedReports() + ",photoFiles=" + result.deletedPhotoFiles());
	}

}
