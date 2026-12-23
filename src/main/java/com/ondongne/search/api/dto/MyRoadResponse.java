package com.ondongne.search.api.dto;

import java.util.List;

/**
 * 수색하는 본인에게만 주는 길 (008 contracts/roads-api.md 3장). 공개 지연과 시작, 끝 가림을 적용하지 않는다.
 *
 * @param lines 확실히 지나간 길 조각
 * @param loose 길에 확실히 맞지 않은 부분의 실제 위치. 방금 걸은 끝부분도 들어간다. {@code [위도, 경도]} 목록
 */
public record MyRoadResponse(String roadVersion, List<Line> lines, List<List<double[]>> loose) {

	/** @param path {@code [위도, 경도]} 목록 */
	public record Line(String id, List<double[]> path) {
	}

}
