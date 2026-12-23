package com.ondongne.search.application;

import java.util.Optional;

import com.ondongne.alert.api.dto.AlertDetailResponse;
import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.CoordPrecision;

import org.springframework.stereotype.Component;

/**
 * 시민에게 보이는 경보의 마지막 목격 지점을 읽는다 (008 contracts/roads-api.md 1장).
 */
@Component
public class LastSeenReader {

	private final AlertQueryService alertQueryService;

	public LastSeenReader(AlertQueryService alertQueryService) {
		this.alertQueryService = alertQueryService;
	}

	/** 시민에게 안 보이는 경보거나 좌표를 모르면 비어 있다. */
	public Optional<LastSeen> find(long alertId) {
		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			return Optional.empty();
		}
		AlertDetailResponse detail = this.alertQueryService.getActiveDetail(alertId);
		if (detail.lastSeenLat() == null || detail.lastSeenLng() == null) {
			return Optional.empty();
		}
		return Optional.of(new LastSeen(detail.lastSeenLat(), detail.lastSeenLng(),
				CoordPrecision.EXACT.name().equals(detail.coordPrecision())));
	}

	/** @param exact 동네 대표 좌표가 아니라 정확한 지점인지 */
	public record LastSeen(double lat, double lng, boolean exact) {
	}

}
