package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 공개 발길 밀집도 조회 응답 DTO (contracts/density.md, 008 contracts/roads-api.md 2장, T-3 비식별 보장).
 * 사용자 식별자, 세션 키, 시각, 순서, 원경로, 완료율, 백분율을 절대 포함하지 않는다. 가린 구간이 있었다는 표시도 넣지 않는다.
 *
 * @param cells 네모 칸. 화면은 {@code roads}가 없을 때 쓴다
 * @param roads 길 단위 발길. 이 경보에서 길을 그릴 수 없으면 {@code null}
 */
public record DensityResponse(long alertId, OffsetDateTime updatedAt, List<CellItem> cells, Roads roads) {

	public record CellItem(String cellHash, int participantCount, int level) {
	}

	/**
	 * @param lines 누군가 지나간 길 조각. id 순서라 걸은 순서를 알 수 없다
	 * @param offRoadCells 길 밖이거나 길 자료가 없는 자리의 칸. cellHash 순서다
	 */
	public record Roads(String roadVersion, List<Line> lines, List<CellItem> offRoadCells) {
	}

	/** @param path {@code [위도, 경도]} 목록 */
	public record Line(String id, int participantCount, int level, List<double[]> path) {
	}

}
