package com.ondongne.alert.release.step;

import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.alert.release.AlertPurgeService;

import org.springframework.stereotype.Component;

/**
 * {@code ALERT} 단계 (005 T026). 실종자 사진, 실종자 행, 착의, 경보 원자료를 {@link AlertPurgeService}로 지운다. 내역은
 * {@code photos=,persons=,appearances=} 꼴이다.
 */
@Component
public class AlertPurgeStepExecutor implements PurgeStepExecutor {

	private final AlertPurgeService purgeService;

	public AlertPurgeStepExecutor(AlertPurgeService purgeService) {
		this.purgeService = purgeService;
	}

	@Override
	public PurgeDomain domain() {
		return PurgeDomain.ALERT;
	}

	@Override
	public StepResult purge(long alertId) {
		return this.purgeService.purge(alertId);
	}

}
