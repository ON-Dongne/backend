package com.ondongne.search.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

/**
 * 걸은 기록을 길 조각에 맞춘다 (008 contracts/road-matching.md 1장). 같은 입력이면 늘 같은 결과를 낸다.
 */
public interface RoadMatcher {

	/**
	 * @param segments 이어진 위치 묶음. 서로 다른 묶음은 60초 넘게 끊긴 것이라 잇지 않는다
	 */
	MatchResult match(List<List<MatchPoint>> segments, RoadStore roads);

	record MatchPoint(double lat, double lng, double accuracyM, OffsetDateTime recordedAt) {
	}

	/**
	 * @param pieceIds 확실히 지나간 조각. {@code LINK}는 없고 겹친 길은 대표 조각으로 바뀌어 있다
	 * @param offRoad 확실히 길 밖이거나 길 자료가 없는 자리의 위치
	 * @param loose {@code pieceIds}에 들어가지 못한 나머지 묶음. 본인 화면에서만 쓴다
	 */
	record MatchResult(Set<String> pieceIds, List<MatchPoint> offRoad, List<List<MatchPoint>> loose) {
	}

}
