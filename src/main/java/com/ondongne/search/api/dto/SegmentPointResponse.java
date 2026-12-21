package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;

/**
 * 유효 이동 구간 내 개별 점 응답.
 */
public record SegmentPointResponse(double lat, double lng, OffsetDateTime recordedAt) {

	public static SegmentPointResponse from(AcceptedSegmentPoint point) {
		return new SegmentPointResponse(point.lat(), point.lng(), TimeConfig.toKst(point.recordedAt()));
	}

}
