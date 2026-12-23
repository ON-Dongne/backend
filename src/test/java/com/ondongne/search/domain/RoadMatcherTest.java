package com.ondongne.search.domain;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadMatcher.MatchPoint;
import com.ondongne.search.domain.RoadMatcher.MatchResult;
import com.ondongne.search.domain.RoadTestFixtures.MemoryRoads;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.ondongne.search.domain.RoadTestFixtures.START;
import static com.ondongne.search.domain.RoadTestFixtures.at;
import static com.ondongne.search.domain.RoadTestFixtures.noisyWalk;
import static com.ondongne.search.domain.RoadTestFixtures.walk;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 길 맞추기 규칙 검증 (008 quickstart 2장 T-1, T-2, T-4, 길 밖). 걸음과 동네는 모두 지어낸 것이다.
 */
@DisplayName("T-1, T-2, T-4 길 맞추기")
class RoadMatcherTest {

	private final RoadMatcher matcher = new HmmRoadMatcher(new RoadProperties());

	@Test
	@DisplayName("T-1: 긴 골목의 절반만 걸으면 걸은 절반만 간 길이 된다")
	void paintsOnlyTheWalkedHalf() {
		RoadStore roads = RoadTestFixtures.longAlley();

		for (int seed = 0; seed < 50; seed++) {
			MatchResult result = match(roads, noisyWalk(new Random(seed), 4, START, at(0, 0), at(200, 0)));

			assertThat(pieces(roads, result)).as("seed %d", seed)
				.allMatch((p) -> p.streetId() == RoadTestFixtures.LONG_ALLEY)
				.allMatch((p) -> RoadTestFixtures.eastOf(p.path().get(0)) < 199);
			// 양 끝은 확실하지 않아 빠질 수 있지만 가운데 60~140m는 늘 나온다
			assertThat(result.pieceIds()).as("seed %d", seed).contains("1-3", "1-4", "1-5", "1-6");
		}
	}

	@Test
	@DisplayName("T-1: 같은 골목을 왕복해도 한 번 걸은 것과 같은 조각이 나온다")
	void roundTripPaintsTheSamePieces() {
		RoadStore roads = RoadTestFixtures.longAlley();

		Set<String> oneWay = match(roads, walk(START, at(0, 0), at(200, 0))).pieceIds();
		Set<String> roundTrip = match(roads, walk(START, at(0, 0), at(200, 0), at(0, 0))).pieceIds();

		assertThat(roundTrip).containsAll(oneWay);
		assertThat(pieces(roads, roundTrip)).allMatch((p) -> p.streetId() == RoadTestFixtures.LONG_ALLEY);
	}

	@Test
	@DisplayName("T-1: 갈림길에서 스친 옆 길은 칠하지 않는다")
	void ignoresTheSideStreetPassedAtTheJunction() {
		RoadStore roads = RoadTestFixtures.longAlley();

		for (int seed = 0; seed < 50; seed++) {
			MatchResult straight = match(roads, noisyWalk(new Random(seed), 5, START, at(20, 0), at(380, 0)));
			assertThat(pieces(roads, straight)).as("seed %d", seed)
				.isNotEmpty()
				.allMatch((p) -> p.streetId() == RoadTestFixtures.LONG_ALLEY);
		}

		// 옆 길로 15m 들어갔다가 바로 나온 경우
		MatchResult peek = match(roads, walk(START, at(20, 0), at(200, 0), at(200, 15), at(200, 0), at(380, 0)));
		assertThat(pieces(roads, peek)).allMatch((p) -> p.streetId() == RoadTestFixtures.LONG_ALLEY);
	}

	@Test
	@DisplayName("T-2: 12m 떨어진 두 골목의 한가운데를 걸으면 어느 쪽도 칠하지 않고 길 밖으로도 보지 않는다")
	void leavesBothParallelAlleysUnpaintedWhenAmbiguous() {
		RoadStore roads = RoadTestFixtures.twoParallelAlleys();

		MatchResult result = match(roads, walk(START, at(5, 6), at(295, 6)));

		assertThat(result.pieceIds()).isEmpty();
		assertThat(result.offRoad()).isEmpty();
		assertThat(result.loose()).hasSize(1);
	}

	@Test
	@DisplayName("T-2: 나란한 두 골목 중 하나 위를 걸으면 옆 골목은 칠하지 않는다")
	void doesNotPaintTheNeighbourAlley() {
		RoadStore roads = RoadTestFixtures.twoParallelAlleys();

		MatchResult result = match(roads, walk(START, at(5, 0), at(295, 0)));

		assertThat(pieces(roads, result)).isNotEmpty().allMatch((p) -> p.streetId() == 1);
	}

	@Test
	@DisplayName("T-4: 60초 넘게 끊긴 두 묶음 사이의 길은 칠하지 않는다")
	void neverPaintsTheGapBetweenSegments() {
		RoadStore roads = RoadTestFixtures.longAlley();
		List<MatchPoint> before = walk(START, at(0, 0), at(140, 0));
		List<MatchPoint> after = walk(START.plusMinutes(10), at(260, 0), at(400, 0));

		MatchResult result = this.matcher.match(List.of(before, after), roads);

		assertThat(pieces(roads, result)).isNotEmpty().noneMatch(RoadMatcherTest::insideGap);
	}

	@Test
	@DisplayName("T-4: 흔들린 위치만 60초 넘게 이어지면 그 사이도 잇지 않는다")
	void neverPaintsAcrossLongInaccurateStretch() {
		RoadStore roads = RoadTestFixtures.longAlley();
		List<MatchPoint> points = new ArrayList<>();
		for (MatchPoint p : walk(START, at(0, 0), at(400, 0))) {
			double east = RoadTestFixtures.eastOf(new RoadPiece.Point(p.lat(), p.lng()));
			points.add((east > 140 && east < 260) ? new MatchPoint(p.lat(), p.lng(), 40, p.recordedAt()) : p);
		}

		MatchResult result = match(roads, points);

		assertThat(pieces(roads, result)).isNotEmpty().noneMatch(RoadMatcherTest::insideGap);
		assertThat(result.loose()).isNotEmpty();
	}

	@Test
	@DisplayName("공원을 가로지르면 둘레 골목은 칠하지 않고 안쪽만 길 밖으로 본다")
	void parkCrossingIsOffRoadOnly() {
		RoadStore roads = RoadTestFixtures.park();

		for (int seed = 0; seed < 20; seed++) {
			MatchResult result = match(roads, noisyWalk(new Random(seed), 4, START, at(0, 120), at(240, 120)));

			assertThat(result.pieceIds()).as("seed %d", seed).isEmpty();
			assertThat(result.offRoad()).as("seed %d", seed).hasSizeGreaterThan(10).allMatch((p) -> {
				double east = RoadTestFixtures.eastOf(new RoadPiece.Point(p.lat(), p.lng()));
				return east > 15 && east < 225;
			});
		}
	}

	@Test
	@DisplayName("길 자료가 없는 자리의 위치는 모두 길 밖으로 보낸다")
	void uncoveredPointsAreOffRoad() {
		List<RoadPiece> pieces = ((MemoryRoads) RoadTestFixtures.longAlley()).pieces();
		RoadStore roads = new MemoryRoads(pieces, 200);

		MatchResult result = match(roads, walk(START, at(20, 0), at(380, 0)));

		assertThat(pieces(roads, result)).isNotEmpty()
			.allMatch((p) -> RoadTestFixtures.eastOf(p.path().get(0)) < 200);
		assertThat(result.offRoad()).isNotEmpty()
			.allMatch((p) -> RoadTestFixtures.eastOf(new RoadPiece.Point(p.lat(), p.lng())) > 200);
	}

	@Test
	@DisplayName("확실히 맞지 않은 끝부분은 loose에 남고, 같은 입력이면 결과가 같다")
	void looseKeepsTheRestAndResultIsDeterministic() {
		RoadStore roads = RoadTestFixtures.longAlley();
		List<MatchPoint> points = noisyWalk(new Random(3), 5, START, at(0, 0), at(200, 0), at(200, 140));

		MatchResult first = match(roads, points);
		MatchResult second = new HmmRoadMatcher(new RoadProperties()).match(List.of(points), roads);

		assertThat(second).isEqualTo(first);
		assertThat(first.pieceIds()).isNotEmpty();
		assertThat(first.loose()).isNotEmpty();
		List<MatchPoint> lastLoose = first.loose().get(first.loose().size() - 1);
		OffsetDateTime end = points.get(points.size() - 1).recordedAt();
		assertThat(lastLoose.get(lastLoose.size() - 1).recordedAt()).isAfter(end.minusSeconds(15));
	}

	@Test
	@DisplayName("빈 기록과 위치 한두 개는 아무것도 칠하지 않는다")
	void tooFewPointsPaintNothing() {
		RoadStore roads = RoadTestFixtures.longAlley();

		assertThat(this.matcher.match(List.of(), roads)).isEqualTo(new MatchResult(Collections.emptySet(), List.of(), List.of()));
		assertThat(match(roads, walk(START, at(50, 0), at(58, 0))).pieceIds()).isEmpty();
	}

	private MatchResult match(RoadStore roads, List<MatchPoint> points) {
		return this.matcher.match(List.of(points), roads);
	}

	/** 양 끝 길 조각 한 개쯤을 뺀 끊긴 구간(160~240m)에 걸치는지. */
	private static boolean insideGap(RoadPiece piece) {
		double from = RoadTestFixtures.eastOf(piece.path().get(0));
		double to = RoadTestFixtures.eastOf(piece.path().get(1));
		return Math.max(from, to) > 161 && Math.min(from, to) < 239;
	}

	private static List<RoadPiece> pieces(RoadStore roads, MatchResult result) {
		return pieces(roads, result.pieceIds());
	}

	private static List<RoadPiece> pieces(RoadStore roads, Set<String> ids) {
		List<RoadPiece> found = ((MemoryRoads) roads).pieces().stream().filter((p) -> ids.contains(p.id())).toList();
		assertThat(found.stream().map(RoadPiece::id).collect(Collectors.toSet())).isEqualTo(ids);
		return found;
	}

}
