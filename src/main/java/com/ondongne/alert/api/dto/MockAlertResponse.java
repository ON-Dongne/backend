package com.ondongne.alert.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;

/**
 * 모의 발령과 시드 다시 만들기의 201 응답 (contracts/admin-alerts.md).
 */
public record MockAlertResponse(long alertId, String status, @JsonProperty("isTest") boolean isTest,
		String extractStatus) {

	public static MockAlertResponse of(Alert alert) {
		return new MockAlertResponse(alert.getId(), alert.getStatus().name(), alert.getSource() == AlertSource.TEST,
				alert.getMissingPerson().getAppearance().getExtractStatus().name());
	}

}
