package com.ondongne.alert.application;

import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다른 도메인(002 수색, 004 제보·관제)이 경보 상태를 확인하는 유일한 입구 (contracts/alerts.md "B가 쓰는 방법").
 * {@code alerts} 테이블을 직접 읽지 말고 이 서비스를 부른다.
 */
@Service
@Transactional(readOnly = true)
public class AlertQueryService {

	private final AlertRepository alertRepository;

	public AlertQueryService(AlertRepository alertRepository) {
		this.alertRepository = alertRepository;
	}

	/**
	 * 경보가 있고 진행 중이면 {@code true}. 없거나 해제된 경보는 구별하지 않고 {@code false}다.
	 */
	public boolean isActive(long alertId) {
		return this.alertRepository.existsByIdAndStatus(alertId, AlertStatus.ACTIVE);
	}

}
