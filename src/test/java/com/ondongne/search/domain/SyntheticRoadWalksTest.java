package com.ondongne.search.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadMatcher.MatchPoint;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.infra.FileRoadStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 골목을 따라 걷는 합성 경로 (008 T030, contracts/road-matching.md 5장).
 */
@DisplayName("합성 참여자가 걷는 골목길")
class SyntheticRoadWalksTest {

	/** 역삼동 표본 안의 여러 자리. */
	private static final List<Point> CENTERS = List.of(new Point(37.5006, 127.0364), new Point(37.4990, 127.0345),
			new Point(37.5025, 127.0385), new Point(37.4985, 127.0390));

	private static final long[] SEEDS = { 1, 7, 42, 2026 };

	private final RoadStore roads = new FileRoadStore(new RoadProperties(), JsonMapper.builder().build());

	private final RoadMatcher matcher = new HmmRoadMatcher(new RoadProperties());

	@Test
	@DisplayName("10명이 60개씩 걸으면 어느 자리, 어느 seed에서도 세 단계가 모두 나온다")
	void everyLevelAppearsWithTenWalkers() {
		for (Point center : CENTERS) {
			for (long seed : SEEDS) {
				Map<Integer, Integer> piecesByLevel = levels(
						SyntheticRoadWalks.generate(this.roads, center, 300, 10, 60, new Random(seed)));
				System.out.printf("합성 10명: seed=%d 단계별 조각=%s%n", seed, piecesByLevel);
				assertThat(piecesByLevel.keySet()).as("seed %d", seed).containsExactly(1, 2, 3);
			}
		}
	}

	@Test
	@DisplayName("반경 안에서 약 10m씩 걷고, 개수를 지킨다")
	void staysInsideTheRadiusInTenMeterSteps() {
		for (int count : new int[] { 2, 20, 60, 200 }) {
			for (int radius : new int[] { 50, 300, 2000 }) {
				List<List<Point>> walks = SyntheticRoadWalks.generate(this.roads, CENTERS.get(0), radius, 9, count,
						new Random(3));
				assertThat(walks).hasSize(9).allSatisfy((walk) -> {
					assertThat(walk).hasSize(count).allMatch((p) -> meters(p, CENTERS.get(0)) < radius + 10);
					for (int i = 1; i < walk.size(); i++) {
						assertThat(meters(walk.get(i - 1), walk.get(i))).isLessThan(22);
					}
				});
			}
		}
	}

	@Test
	@DisplayName("길 자료가 없는 자리면 빈 목록이다")
	void emptyWithoutRoadData() {
		assertThat(SyntheticRoadWalks.generate(this.roads, new Point(37.59, 127.0364), 300, 5, 60, new Random(1)))
			.isEmpty();
	}

	private Map<Integer, Integer> levels(List<List<Point>> walks) {
		Map<String, Integer> walkers = new HashMap<>();
		for (List<Point> walk : walks) {
			List<AcceptedSegmentPoint> track = new ArrayList<>();
			for (Point p : walk) {
				track.add(new AcceptedSegmentPoint(p.lat(), p.lng(), 5, RoadTestFixtures.START.plusSeconds(10L * track.size())));
			}
			List<List<MatchPoint>> open = PublicTrackFilter
				.select(List.of(track), SearchSessionStatus.COMPLETED, RoadTestFixtures.START, Duration.ofMinutes(5), 3, 50, 15)
				.segments()
				.stream()
				.map((segment) -> segment.stream()
					.map((p) -> new MatchPoint(p.lat(), p.lng(), p.accuracyM(), p.recordedAt()))
					.toList())
				.toList();
			Set<String> pieces = this.matcher.match(open, this.roads).pieceIds();
			pieces.forEach((id) -> walkers.merge(id, 1, Integer::sum));
		}
		Map<Integer, Integer> levels = new TreeMap<>();
		walkers.values().forEach((count) -> levels.merge((int) DensityCell.levelFor(count), 1, Integer::sum));
		return levels;
	}

	private static double meters(Point a, Point b) {
		return TrackEvaluator.haversineMeters(a.lat(), a.lng(), b.lat(), b.lng());
	}

}
