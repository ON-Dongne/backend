package com.ondongne.push.application;

import com.ondongne.push.api.dto.PushCountsResponse;
import com.ondongne.push.domain.PushAlert;
import com.ondongne.push.infra.PushAlertRepository;
import com.ondongne.push.infra.PushDeliveryRepository;

import org.springframework.stereotype.Service;

/**
 * 관제 화면의 보낸 대수 (FR-021). 동네, 거리, 휴대폰을 알 수 있는 값은 주지 않는다.
 */
@Service
public class PushCountService {

	private final PushAlertRepository alerts;

	private final PushDeliveryRepository deliveries;

	public PushCountService(PushAlertRepository alerts, PushDeliveryRepository deliveries) {
		this.alerts = alerts;
		this.deliveries = deliveries;
	}

	/** 알린 적이 없는 경보는 모두 0이다. */
	public PushCountsResponse counts(long alertId) {
		PushAlert alert = this.alerts.findById(alertId).orElse(new PushAlert(alertId, false, null, null, 0, 0, 0, 0));
		return new PushCountsResponse(alertId, alert.sentCount(), alert.failedCount(),
				this.deliveries.countWaiting(alertId), alert.releasedSentCount(), alert.releasedFailedCount());
	}

}
