package com.ondongne.search.api.dto;

import java.util.List;

/**
 * 마이 누적 수색 통계 및 기록 목록 응답 (contracts/searches.md, FR-023, FR-024).
 */
public record MySearchesResponse(int totalCompletedCount, long totalDistanceM, List<MySearchItemResponse> items) {

}
