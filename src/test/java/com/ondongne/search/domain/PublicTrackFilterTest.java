package com.ondongne.search.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.ondongne.search.domain.PublicTrackFilter.PublicTrack;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.ondongne.search.domain.RoadTestFixtures.START;
import static com.ondongne.search.domain.RoadTestFixtures.at;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-3 공개용 입력 고르기 (008 contracts/road-matching.md 2장, research.md 4장).
 */
@DisplayName("T-3 시작과 끝 50m, 004 공개 지연 가리기")
class PublicTrackFilterTest {

	private static final Duration DELAY = Duration.ofMinutes(5);

	private static final int TAIL_CELLS = 3;

	private static final double GUARD_M = 50;

	private static final double MAX_ACCURACY_M = 15;

	@Test
	@DisplayName("종료된 수색은 시작과 끝에서 직선 50m 안의 위치가 빠진다")
	void completedTrackHidesBothEnds() {
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(300, 0));

		PublicTrack result = select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1));

		assertThat(result.segments()).hasSize(1);
		assertThat(result.segments().get(0)).hasSizeGreaterThan(40)
			.allMatch((p) -> meters(p, walk.get(0)) > GUARD_M && meters(p, walk.get(walk.size() - 1)) > GUARD_M);
		assertThat(result.publicCells()).isEqualTo(Geohash.collectVisitedCells(result.segments()))
			.doesNotContain(cell(walk.get(0)), cell(walk.get(walk.size() - 1)));
	}

	@Test
	@DisplayName("50m보다 멀리 가지 않은 수색은 아무것도 남지 않는다")
	void shortTripLeavesNothing() {
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(45, 0), at(0, 0), at(0, 45), at(0, 0));

		assertThat(select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1)))
			.isEqualTo(new PublicTrack(List.of(), Set.of()));
		assertThat(select(List.of(), SearchSessionStatus.COMPLETED, START).segments()).isEmpty();
	}

	@Test
	@DisplayName("가만히 서 있던 시작과 끝은 오래 흔들려도 가려진다")
	void standingStillDoesNotWearOutTheGuard() {
		List<AcceptedSegmentPoint> points = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			points.add(point((i % 2 == 0) ? 0 : 12, 0, START.plusSeconds(i * 10L)));
		}
		OffsetDateTime moved = START.plusSeconds(1000);
		points.addAll(walk(moved, at(12, 0), at(300, 0)));
		OffsetDateTime arrived = points.get(points.size() - 1).recordedAt();
		for (int i = 1; i <= 100; i++) {
			points.add(point((i % 2 == 0) ? 300 : 288, 0, arrived.plusSeconds(i * 10L)));
		}

		PublicTrack result = select(List.of(points), SearchSessionStatus.COMPLETED, arrived.plusHours(1));

		assertThat(result.segments()).hasSize(1);
		assertThat(result.segments().get(0)).allMatch((p) -> meters(p, point(0, 0, START)) > GUARD_M
				&& meters(p, point(300, 0, START)) > GUARD_M);
	}

	@Test
	@DisplayName("첫 위치와 마지막 위치가 튀어도 실제 출발지와 도착지에서 50m가 가려진다")
	void jumpedFirstAndLastPointsKeepTheGuard() {
		// 002는 정확도 50m까지 받는다. 출발지(0)와 도착지(300)에서 걷는 반대쪽으로 40m 튀었다
		List<AcceptedSegmentPoint> walk = new ArrayList<>(walk(START, at(0, 0), at(300, 0)));
		walk.set(0, point(-40, 0, 45, walk.get(0).recordedAt()));
		walk.set(walk.size() - 1, point(340, 0, 45, walk.get(walk.size() - 1).recordedAt()));

		PublicTrack result = select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1));

		assertThat(result.segments()).hasSize(1);
		assertThat(result.segments().get(0)).hasSizeGreaterThan(40).allMatch(PublicTrackFilterTest::isInsideGuard);
	}

	@Test
	@DisplayName("시작과 끝 가까이에서 한 번 멀리 튄 위치로 가림이 일찍 끝나지 않는다")
	void oneOutlierDoesNotEndTheGuard() {
		List<AcceptedSegmentPoint> walk = new ArrayList<>(walk(START, at(0, 0), at(300, 0)));
		int near = 3;
		int nearEnd = walk.size() - 4;
		walk.set(near, point(60, 0, 45, walk.get(near).recordedAt()));
		walk.set(nearEnd, point(240, 0, 45, walk.get(nearEnd).recordedAt()));

		PublicTrack result = select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1));

		assertThat(result.segments().get(0)).hasSizeGreaterThan(40).allMatch(PublicTrackFilterTest::isInsideGuard);
	}

	@Test
	@DisplayName("믿을 만한 위치가 하나도 없으면 시작과 끝을 알 수 없어 공개하지 않는다")
	void nothingIsPublicWithoutAnAccuratePoint() {
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(300, 0)).stream()
			.map((p) -> new AcceptedSegmentPoint(p.lat(), p.lng(), 30, p.recordedAt()))
			.toList();

		assertThat(select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1)).segments()).isEmpty();
	}

	@Test
	@DisplayName("집 앞을 다시 지나가도 처음 50m를 벗어나기 전 기록만 시작으로 가린다")
	void startGuardAppliesOnlyBeforeFirstLeaving() {
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(150, 0), at(-150, 0));

		PublicTrack result = select(List.of(walk), SearchSessionStatus.COMPLETED, START.plusHours(1));

		assertThat(result.segments().get(0)).anyMatch((p) -> meters(p, walk.get(0)) < 5);
	}

	@Test
	@DisplayName("진행 중 수색은 가려도 004가 공개하는 칸을 넘지 않고 최근 위치 50m도 뺀다")
	void activeTrackNeverExceedsTheDensityRules() {
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(900, 0));
		OffsetDateTime last = walk.get(walk.size() - 1).recordedAt();

		for (int waited : new int[] { 0, 60, 299, 300, 3600 }) {
			OffsetDateTime now = last.plusSeconds(waited);
			Set<String> eligible = Geohash.collectEligibleActiveCells(List.of(walk), now, DELAY, TAIL_CELLS);
			PublicTrack result = select(List.of(walk), SearchSessionStatus.ACTIVE, now);

			assertThat(result.publicCells()).as("%d초 뒤", waited).isNotEmpty().isSubsetOf(eligible);
			assertThat(result.segments()).allSatisfy((run) -> assertThat(run)
				.allMatch((p) -> eligible.contains(cell(p)) && meters(p, walk.get(walk.size() - 1)) > GUARD_M));
		}
	}

	@Test
	@DisplayName("방금 다시 지난 칸은 감추고 그 앞뒤를 잇지 않는다")
	void splitsAroundHiddenCells() {
		// 북쪽으로 가로질러 간 뒤 한 바퀴 돌아와 처음 길의 가운데(x=300)에 멈췄다
		List<AcceptedSegmentPoint> walk = walk(START, at(0, 0), at(600, 0), at(600, 200), at(300, 200), at(300, 0));
		AcceptedSegmentPoint last = walk.get(walk.size() - 1);

		PublicTrack result = select(List.of(walk), SearchSessionStatus.ACTIVE, last.recordedAt());

		assertThat(result.publicCells()).doesNotContain(cell(last));
		assertThat(result.segments()).hasSizeGreaterThanOrEqualTo(2);
		assertThat(Geohash.collectVisitedCells(result.segments())).doesNotContain(cell(last));
	}

	@Test
	@DisplayName("60초 넘게 끊긴 묶음은 가린 뒤에도 따로 남는다")
	void keepsSegmentsApart() {
		List<AcceptedSegmentPoint> first = walk(START, at(0, 0), at(200, 0));
		List<AcceptedSegmentPoint> second = walk(START.plusMinutes(20), at(400, 0), at(600, 0));

		PublicTrack result = select(List.of(first, second), SearchSessionStatus.COMPLETED, START.plusHours(1));

		assertThat(result.segments()).hasSize(2);
		assertThat(result.publicCells()).doesNotContain(cell(point(300, 0, START)));
	}

	private static PublicTrack select(List<List<AcceptedSegmentPoint>> segments, SearchSessionStatus status,
			OffsetDateTime now) {
		return PublicTrackFilter.select(segments, status, now, DELAY, TAIL_CELLS, GUARD_M, MAX_ACCURACY_M);
	}

	private static List<AcceptedSegmentPoint> walk(OffsetDateTime start, double[]... corners) {
		return RoadTestFixtures.walk(start, corners)
			.stream()
			.map((p) -> new AcceptedSegmentPoint(p.lat(), p.lng(), p.accuracyM(), p.recordedAt()))
			.toList();
	}

	private static AcceptedSegmentPoint point(double eastM, double northM, OffsetDateTime at) {
		return point(eastM, northM, 5, at);
	}

	private static AcceptedSegmentPoint point(double eastM, double northM, double accuracyM, OffsetDateTime at) {
		Point p = RoadTestFixtures.toPoint(eastM, northM);
		return new AcceptedSegmentPoint(p.lat(), p.lng(), accuracyM, at);
	}

	/** 0에서 300까지 걸은 기록에서 양 끝 50m를 벗어난 위치인지 */
	private static boolean isInsideGuard(AcceptedSegmentPoint p) {
		return meters(p, point(0, 0, START)) > GUARD_M && meters(p, point(300, 0, START)) > GUARD_M;
	}

	private static double meters(AcceptedSegmentPoint a, AcceptedSegmentPoint b) {
		return TrackEvaluator.haversineMeters(a.lat(), a.lng(), b.lat(), b.lng());
	}

	private static String cell(AcceptedSegmentPoint p) {
		return Geohash.encode8(p.lat(), p.lng());
	}

}
