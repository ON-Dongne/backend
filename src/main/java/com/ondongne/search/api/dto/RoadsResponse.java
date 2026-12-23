package com.ondongne.search.api.dto;

import java.util.List;

/**
 * 마지막 목격 지점 둘레의 길 (008 contracts/roads-api.md 1장). 경보와 상관없는 지도 자료라 누가 지나갔는지는 없다.
 *
 * @param roadVersion 서버에 길 자료가 없으면 {@code null}
 * @param pieces {@link Status#READY}가 아니면 비어 있다
 */
public record RoadsResponse(long alertId, Status status, String roadVersion, List<Piece> pieces,
		Attribution attribution) {

	public enum Status {

		READY,
		/** 동네까지만 알거나 위치를 모른다. */
		NO_EXACT_LOCATION,
		/** 목격 지점의 길 자료가 없다. */
		NO_ROAD_DATA

	}

	/**
	 * @param kind {@code ALLEY} 또는 {@code OTHER}
	 * @param path {@code [위도, 경도]} 목록
	 */
	public record Piece(String id, String kind, List<double[]> path) {
	}

	/** 길 자료를 쓰는 화면에 늘 보여야 하는 출처. */
	public record Attribution(String text, String url) {

		public static final Attribution OPEN_STREET_MAP = new Attribution("© OpenStreetMap contributors",
				"https://www.openstreetmap.org/copyright");

	}

}
