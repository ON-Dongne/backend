package com.ondongne.search.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadMatcher.MatchPoint;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.infra.FileRoadStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 역삼동 표본 길 위를 지어낸 걸음 600번으로 걸어 맞추기 결과를 잰다 (008 T018, research.md 3장).
 *
 * <p>휴대폰으로 걸은 기록이 아니다. 이 시험이 통과해도 SC-002를 만족했다고 보지 않는다.
 */
@DisplayName("표본 길 위의 지어낸 걸음 600번")
class RoadMatcherSampleTest {

	private static final double LAT = 37.5006;

	private static final double LNG = 127.0364;

	private static final int WALKS = 120;

	private static final double WALK_M = 800;

	/** 008 FR-010이 가리는 거리. 공개되지 않는 양 끝은 비율에서 뺀다. */
	private static final double GUARD_M = 50;

	private static final double SAME_ROAD_M = 12;

	private final RoadStore roads = new FileRoadStore(new RoadProperties(), JsonMapper.builder().build());

	private final RoadMatcher matcher = new HmmRoadMatcher(new RoadProperties());

	private final Map<String, RoadPiece> pieces = this.roads.findNear(LAT, LNG, 900)
		.stream()
		.collect(Collectors.toMap(RoadPiece::id, (p) -> p));

	private final Map<String, List<RoadPiece>> piecesByNode = new HashMap<>();

	private final List<String> starts;

	RoadMatcherSampleTest() {
		this.pieces.values().stream().sorted(java.util.Comparator.comparing(RoadPiece::id)).forEach((p) -> {
			this.piecesByNode.computeIfAbsent(p.nodeA(), (ignored) -> new ArrayList<>()).add(p);
			this.piecesByNode.computeIfAbsent(p.nodeB(), (ignored) -> new ArrayList<>()).add(p);
		});
		this.starts = largestComponent().stream()
			.filter((node) -> distance(nodePoint(node), new Point(LAT, LNG)) < 400)
			.sorted()
			.toList();
	}

	@Test
	@DisplayName("오차 8m까지 걸은 길이 70% 넘게 나오고 잘못 칠한 조각은 0.5% 이하다")
	void measuresSixHundredWalks() {
		System.out.println("=== 008 T018 지어낸 걸음 (좌표 없음) ===");
		System.out.println("오차 | 나온 비율 | 골목 | 큰길, 진입로 | 잘못 칠한 조각/칠한 조각 | 잘못 칠한 걸음 | 70% 미만 걸음 | 걸음당 ms");
		for (double error : new double[] { 3, 5, 8, 10, 12 }) {
			Result r = measure(error);
			System.out.printf("%.0fm | %.1f%% | %.1f%% | %.1f%% | %d/%d (%.0fm) | %d/%d | %d/%d | %.1f%n", error,
					100 * r.ratio(), 100.0 * r.alleyFound / r.alleyWalked, 100.0 * r.otherFound / r.otherWalked, r.wrong,
					r.painted, r.wrongM, r.walksWithWrong, WALKS, r.lowWalks, WALKS, r.nanos / 1e6 / WALKS);
			if (error <= 8) {
				assertThat(r.ratio()).as("오차 %.0fm에서 걸은 길이 나온 비율", error).isGreaterThan(0.7);
				assertThat((double) r.wrong / r.painted).as("오차 %.0fm에서 잘못 칠한 비율", error).isLessThanOrEqualTo(0.005);
			}
		}
	}

	private Result measure(double error) {
		Random random = new Random(20261223L + (long) error);
		Result r = new Result();
		for (int n = 0; n < WALKS; n++) {
			List<Point> path = new ArrayList<>();
			Set<String> walked = randomWalk(random, path);
			List<MatchPoint> points = RoadTestFixtures.noisyWalk(random, error, RoadTestFixtures.START, path);

			long started = System.nanoTime();
			Set<String> found = this.matcher.match(List.of(points), this.roads).pieceIds();
			r.nanos += System.nanoTime() - started;

			Set<String> expected = visible(walked, path);
			Set<String> painted = visible(found, path);
			long hit = expected.stream().filter(painted::contains).count();
			for (String id : expected) {
				boolean alley = this.pieces.get(id).kind() == Kind.ALLEY;
				int one = painted.contains(id) ? 1 : 0;
				r.alleyWalked += alley ? 1 : 0;
				r.alleyFound += alley ? one : 0;
				r.otherWalked += alley ? 0 : 1;
				r.otherFound += alley ? 0 : one;
			}
			List<String> wrong = painted.stream()
				.filter((id) -> !expected.contains(id) && !looksLikeTheSameRoad(this.pieces.get(id), path))
				.toList();
			r.painted += painted.size();
			r.wrong += wrong.size();
			r.wrongM += wrong.stream().mapToDouble((id) -> length(this.pieces.get(id))).sum();
			r.walksWithWrong += wrong.isEmpty() ? 0 : 1;
			r.lowWalks += (expected.size() > 5 && hit < 0.7 * expected.size()) ? 1 : 0;
		}
		return r;
	}

	/** 이어진 길을 막 고르며 걷는다. 막다른 길이 아니면 바로 되돌아가지 않는다. 지나간 조각(겹친 길은 대표 조각)을 돌려준다. */
	private Set<String> randomWalk(Random random, List<Point> path) {
		Set<String> walked = new HashSet<>();
		String node = this.starts.get(random.nextInt(this.starts.size()));
		RoadPiece previous = null;
		double length = 0;
		while (length < WALK_M) {
			List<RoadPiece> options = new ArrayList<>();
			for (RoadPiece piece : this.piecesByNode.get(node)) {
				if (piece != previous && distance(nodePoint(other(piece, node)), new Point(LAT, LNG)) < 480) {
					options.add(piece);
				}
			}
			RoadPiece piece = options.isEmpty() ? previous : options.get(random.nextInt(options.size()));
			List<Point> points = new ArrayList<>(piece.path());
			if (!piece.nodeA().equals(node)) {
				Collections.reverse(points);
			}
			path.addAll(points);
			walked.add((piece.representativeId() != null) ? piece.representativeId() : piece.id());
			length += length(piece);
			node = other(piece, node);
			previous = piece;
		}
		return walked;
	}

	private Set<String> visible(Set<String> ids, List<Point> path) {
		return ids.stream().filter((id) -> {
			RoadPiece piece = this.pieces.get(id);
			return piece.kind() != Kind.LINK && distance(middle(piece), path.get(0)) > GUARD_M
					&& distance(middle(piece), path.get(path.size() - 1)) > GUARD_M;
		}).collect(Collectors.toSet());
	}

	/**
	 * 걸은 선이 이 조각 옆을 나란히(30도 미만) 12m 안으로 지나갔으면 화면에서 같은 길로 본다. 꺾은 자리에서 곧장 더 칠한
	 * 조각은 옆이 아니라 앞이라 잘못 칠한 것으로 센다.
	 */
	private static boolean looksLikeTheSameRoad(RoadPiece piece, List<Point> path) {
		Point m = middle(piece);
		double bearing = bearing(piece.path().get(0), piece.path().get(piece.path().size() - 1));
		for (int i = 1; i < path.size(); i++) {
			if (path.get(i - 1).equals(path.get(i))) {
				continue;
			}
			double diff = Math.abs(bearing(path.get(i - 1), path.get(i)) - bearing);
			if (Math.min(diff, 180 - diff) < 30 && sideDistance(m, path.get(i - 1), path.get(i)) < SAME_ROAD_M) {
				return true;
			}
		}
		return false;
	}

	private Set<String> largestComponent() {
		Set<String> largest = Set.of();
		Set<String> seen = new HashSet<>();
		for (String start : this.piecesByNode.keySet().stream().sorted().toList()) {
			if (!seen.add(start)) {
				continue;
			}
			Set<String> component = new HashSet<>(Set.of(start));
			List<String> queue = new ArrayList<>(List.of(start));
			for (int i = 0; i < queue.size(); i++) {
				for (RoadPiece piece : this.piecesByNode.get(queue.get(i))) {
					if (component.add(other(piece, queue.get(i)))) {
						queue.add(other(piece, queue.get(i)));
					}
				}
			}
			seen.addAll(component);
			largest = (component.size() > largest.size()) ? component : largest;
		}
		return largest;
	}

	private Point nodePoint(String node) {
		RoadPiece piece = this.piecesByNode.get(node).get(0);
		return piece.nodeA().equals(node) ? piece.path().get(0) : piece.path().get(piece.path().size() - 1);
	}

	private static String other(RoadPiece piece, String node) {
		return piece.nodeA().equals(node) ? piece.nodeB() : piece.nodeA();
	}

	private static Point middle(RoadPiece piece) {
		Point a = piece.path().get(0);
		Point b = piece.path().get(piece.path().size() - 1);
		return new Point((a.lat() + b.lat()) / 2, (a.lng() + b.lng()) / 2);
	}

	private static double length(RoadPiece piece) {
		double sum = 0;
		for (int i = 1; i < piece.path().size(); i++) {
			sum += distance(piece.path().get(i - 1), piece.path().get(i));
		}
		return sum;
	}

	private static double distance(Point a, Point b) {
		return TrackEvaluator.haversineMeters(a.lat(), a.lng(), b.lat(), b.lng());
	}

	private static double bearing(Point a, Point b) {
		double east = (b.lng() - a.lng()) * Math.cos(Math.toRadians(LAT));
		return (Math.toDegrees(Math.atan2(b.lat() - a.lat(), east)) + 360) % 180;
	}

	/** 점이 선분의 옆에 있을 때의 거리. 앞이나 뒤에 있으면 무한대다. */
	private static double sideDistance(Point p, Point a, Point b) {
		double k = Math.cos(Math.toRadians(LAT));
		double dx = (b.lng() - a.lng()) * k;
		double dy = b.lat() - a.lat();
		double t = (((p.lng() - a.lng()) * k) * dx + (p.lat() - a.lat()) * dy) / (dx * dx + dy * dy);
		double slack = 3 / distance(a, b);
		return (t < -slack || t > 1 + slack) ? Double.POSITIVE_INFINITY
				: distance(p, new Point(a.lat() + dy * t, a.lng() + (b.lng() - a.lng()) * t));
	}

	private static final class Result {

		int alleyWalked;

		int alleyFound;

		int otherWalked;

		int otherFound;

		int painted;

		int wrong;

		double wrongM;

		int walksWithWrong;

		int lowWalks;

		long nanos;

		double ratio() {
			return (double) (this.alleyFound + this.otherFound) / (this.alleyWalked + this.otherWalked);
		}

	}

}
