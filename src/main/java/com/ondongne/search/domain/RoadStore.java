package com.ondongne.search.domain;

import java.util.List;
import java.util.Optional;

/**
 * 길 자료 읽기 (008 contracts/road-data.md 4장).
 */
public interface RoadStore {

	/** 길 자료의 roadVersion. 자료가 하나도 없으면 비어 있다. */
	Optional<String> version();

	/** 이 자리의 길 자료가 있는지. 길이 없는 산이나 바다도 자료가 있으면 {@code true}다. */
	boolean covers(double lat, double lng);

	/** 반경 안을 지나는 길 조각. {@link RoadPiece.Kind#LINK}도 들어 있고 id 순서다. */
	List<RoadPiece> findNear(double lat, double lng, double radiusM);

}
