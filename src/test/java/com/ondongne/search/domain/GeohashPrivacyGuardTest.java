package com.ondongne.search.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 진행 중(ACTIVE) 수색 세션 밀집도 실시간 추적 방지 규칙(5분 이탈 지연, 최근 3개 고유 셀 제외) 단위 테스트.
 */
@DisplayName("Geohash ACTIVE 밀집도 보호 장치 단위 검증")
class GeohashPrivacyGuardTest {

	private static final Duration DELAY = Duration.ofMinutes(5);

	private static final int TAIL_EXCLUDE = 3;

	private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 21, 16, 0, 0, 0, ZoneOffset.ofHours(9));

	// 위도 0.0003도 간격(약 33m)으로 인접하지 않은 서로 다른 Geohash-8 셀 5개 생성
	private static final double C1_LAT = 37.500000;

	private static final double C2_LAT = 37.500300;

	private static final double C3_LAT = 37.500600;

	private static final double C4_LAT = 37.500900;

	private static final double C5_LAT = 37.501200;

	private static final double LNG = 127.036000;

	private static final double ACCURACY_M = 10.0;

	private static final String C1 = Geohash.encode8(C1_LAT, LNG);

	private static final String C2 = Geohash.encode8(C2_LAT, LNG);

	private static final String C3 = Geohash.encode8(C3_LAT, LNG);

	private static final String C4 = Geohash.encode8(C4_LAT, LNG);

	private static final String C5 = Geohash.encode8(C5_LAT, LNG);

	@Test
	@DisplayName("고유 셀이 3개 이하이면 이탈 시각이 지나도 빈 집합을 반환한다")
	void returnsEmptyWhenUniqueCellsAtOrBelowTailExcludeCount() {
		assertThat(Set.of(C1, C2, C3, C4, C5)).hasSize(5);

		List<List<AcceptedSegmentPoint>> threeCells = List.of(seg(C1_LAT, NOW.minusMinutes(20)),
				seg(C2_LAT, NOW.minusMinutes(15)), seg(C3_LAT, NOW.minusMinutes(10)));

		assertThat(Geohash.collectEligibleActiveCells(threeCells, NOW, DELAY, TAIL_EXCLUDE)).isEmpty();
		assertThat(Geohash.collectEligibleActiveCells(List.of(), NOW, DELAY, TAIL_EXCLUDE)).isEmpty();
		assertThat(Geohash.collectEligibleActiveCells(null, NOW, DELAY, TAIL_EXCLUDE)).isEmpty();
	}

	@Test
	@DisplayName("이탈 후 5분 미만이면 최근 3개 바깥 셀이라도 제외한다")
	void excludesCellWhenDepartureDelayNotElapsed() {
		List<List<AcceptedSegmentPoint>> segments = List.of(seg(C1_LAT, NOW.minusMinutes(6)),
				seg(C2_LAT, NOW.minusMinutes(4).minusSeconds(59)), seg(C3_LAT, NOW.minusMinutes(3)),
				seg(C4_LAT, NOW.minusMinutes(2)));

		// C1 이탈 시각 = NOW - 4m59s (5분 미달)
		assertThat(Geohash.collectEligibleActiveCells(segments, NOW, DELAY, TAIL_EXCLUDE)).isEmpty();
	}

	@Test
	@DisplayName("정확히 departedAt + 5분 == now 경계에서는 포함되고 1밀리초 모자라면 제외된다")
	void enforcesExactFiveMinuteBoundary() {
		List<List<AcceptedSegmentPoint>> segments = List.of(seg(C1_LAT, NOW.minusMinutes(10)),
				seg(C2_LAT, NOW.minusMinutes(5)), seg(C3_LAT, NOW.minusMinutes(3)), seg(C4_LAT, NOW.minusMinutes(1)));

		assertThat(Geohash.collectEligibleActiveCells(segments, NOW, DELAY, TAIL_EXCLUDE)).containsExactly(C1);
		assertThat(Geohash.collectEligibleActiveCells(segments, NOW.minusNanos(1_000_000L), DELAY, TAIL_EXCLUDE))
			.isEmpty();
	}

	@Test
	@DisplayName("최근 3개 고유 셀은 모두 5분 이상 전에 이탈했어도 제외된다")
	void excludesLastThreeUniqueCellsEvenWhenDepartedOverFiveMinutesAgo() {
		List<List<AcceptedSegmentPoint>> segments = List.of(seg(C1_LAT, NOW.minusMinutes(30)),
				seg(C2_LAT, NOW.minusMinutes(25)), seg(C3_LAT, NOW.minusMinutes(20)), seg(C4_LAT, NOW.minusMinutes(15)),
				seg(C5_LAT, NOW.minusMinutes(10)));

		// C3은 NOW-15m, C4는 NOW-10m에 이탈했지만 최근 3개(C3, C4, C5)라 제외된다.
		assertThat(Geohash.collectEligibleActiveCells(segments, NOW, DELAY, TAIL_EXCLUDE)).containsExactly(C1, C2);
	}

	@Test
	@DisplayName("이전 셀을 재방문하면 해당 셀이 목록 끝으로 이동해 이탈 시각이 초기화된다")
	void revisitMovesCellToTailAndResetsDepartureTime() {
		List<List<AcceptedSegmentPoint>> segments = List.of(seg(C1_LAT, NOW.minusMinutes(20)),
				seg(C2_LAT, NOW.minusMinutes(15)), seg(C3_LAT, NOW.minusMinutes(12)), seg(C4_LAT, NOW.minusMinutes(4)),
				seg(C5_LAT, NOW.minusMinutes(2)), seg(C1_LAT, NOW.minusSeconds(30)));

		// 순서: [C2(이탈 -12m), C3(이탈 -4m), C4(이탈 -2m), C5(이탈 -30s), C1(null)]
		assertThat(Geohash.collectEligibleActiveCells(segments, NOW, DELAY, TAIL_EXCLUDE)).containsExactly(C2);
	}

	@Test
	@DisplayName("같은 세그먼트 내 10m 보간은 중간 셀에도 보간된 이탈 시각을 부여하고 동일 시각 점도 안전히 처리한다")
	void intraSegmentInterpolationAssignsMonotonicSampleTimes() {
		// C1 -> C5를 단일 세그먼트로 10분 동안 이동 (약 133m, 약 0.22m/s)
		List<List<AcceptedSegmentPoint>> singleSegment = List.of(List.of(
				new AcceptedSegmentPoint(C1_LAT, LNG, ACCURACY_M, NOW.minusMinutes(12)),
				new AcceptedSegmentPoint(C5_LAT, LNG, ACCURACY_M, NOW.minusMinutes(2))));

		Set<String> eligible = Geohash.collectEligibleActiveCells(singleSegment, NOW, DELAY, TAIL_EXCLUDE);
		assertThat(eligible).isNotEmpty();
		assertThat(eligible).contains(C1);
		assertThat(eligible).doesNotContain(C5);

		// deltaNanos <= 0 (동일 시각/역순) 안전 처리 검증: 같은 세그먼트 보간 셀 중 마지막 3개만 제외된다
		List<List<AcceptedSegmentPoint>> sameTimestamp = List.of(List.of(
				new AcceptedSegmentPoint(C1_LAT, LNG, ACCURACY_M, NOW.minusMinutes(10)),
				new AcceptedSegmentPoint(C2_LAT, LNG, ACCURACY_M, NOW.minusMinutes(10)),
				new AcceptedSegmentPoint(C3_LAT, LNG, ACCURACY_M, NOW.minusMinutes(10)),
				new AcceptedSegmentPoint(C4_LAT, LNG, ACCURACY_M, NOW.minusMinutes(10))));
		Set<String> allVisited = Geohash.collectVisitedCells(sameTimestamp);
		Set<String> sameResult = Geohash.collectEligibleActiveCells(sameTimestamp, NOW, DELAY, TAIL_EXCLUDE);
		assertThat(sameResult).hasSize(allVisited.size() - TAIL_EXCLUDE);
		assertThat(sameResult).contains(C1).doesNotContain(C4);
	}

	@Test
	@DisplayName("단절된 서로 다른 세그먼트 사이는 보간 연결하지 않는다")
	void neverInterpolatesAcrossGapSegments() {
		double farLat = 37.503000;
		String farCell = Geohash.encode8(farLat, LNG);
		String midCell = Geohash.encode8((C1_LAT + farLat) / 2.0, LNG);

		List<List<AcceptedSegmentPoint>> gapped = List.of(seg(C1_LAT, NOW.minusMinutes(20)),
				seg(farLat, NOW.minusMinutes(15)), seg(C2_LAT, NOW.minusMinutes(10)), seg(C3_LAT, NOW.minusMinutes(8)),
				seg(C4_LAT, NOW.minusMinutes(1)));

		Set<String> eligible = Geohash.collectEligibleActiveCells(gapped, NOW, DELAY, TAIL_EXCLUDE);
		assertThat(eligible).containsExactly(C1, farCell);
		assertThat(eligible).doesNotContain(midCell);
	}

	private static List<AcceptedSegmentPoint> seg(double lat, OffsetDateTime recordedAt) {
		return List.of(new AcceptedSegmentPoint(lat, LNG, ACCURACY_M, recordedAt));
	}

}
