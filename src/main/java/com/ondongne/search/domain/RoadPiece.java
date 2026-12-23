package com.ondongne.search.domain;

import java.util.List;
import java.util.Objects;

/**
 * 갈림길에서 자르고 다시 20m 이하로 나눈 길 조각 (008 data-model.md 1장). 경보와 관계없는 지도 자료다.
 *
 * @param id {@code {OSM way id}-{순번}}. 같은 roadVersion 안에서만 뜻이 있다
 * @param nodeA 한쪽 끝 이름. 다른 조각과 같으면 이어진 길이다
 * @param representativeId 겹친 길이면 대신 세는 조각의 id. {@link Kind#LINK}에만 있고 없으면 {@code null}
 */
public record RoadPiece(String id, Kind kind, String nodeA, String nodeB, long streetId, String representativeId,
		List<Point> path) {

	public RoadPiece {
		Objects.requireNonNull(id, "id must not be null");
		Objects.requireNonNull(kind, "kind must not be null");
		Objects.requireNonNull(nodeA, "nodeA must not be null");
		Objects.requireNonNull(nodeB, "nodeB must not be null");
		path = List.copyOf(path);
		if (path.size() < 2) {
			throw new IllegalArgumentException("path must have at least two points");
		}
	}

	public enum Kind {

		/** 골목. */
		ALLEY,
		/** 큰길과 진입로. */
		OTHER,
		/** 건널목과 겹친 길. 잇는 데만 쓰고 화면과 집계에 나오지 않는다. */
		LINK

	}

	public record Point(double lat, double lng) {
	}

}
