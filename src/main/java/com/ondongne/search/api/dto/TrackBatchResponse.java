package com.ondongne.search.api.dto;

import java.util.List;

/**
 * 위치 묶음 저장 응답 {@code POST /api/searches/{sessionId}/tracks} (contracts/searches.md).
 *
 * @param myRoad 본인 길. 맞출 수 없으면 {@code null} (008 contracts/roads-api.md 3장)
 */
public record TrackBatchResponse(long sessionId, String status, int distanceM, int validPointCount, int lastClientSeq,
		BatchSummary batch, List<List<SegmentPointResponse>> segments, MyRoadResponse myRoad) {

	public record BatchSummary(int receivedCount, int acceptedCount, int duplicateCount, int rejectedAccuracyCount,
			int rejectedSpeedCount) {

	}

}
