package com.ondongne.search.domain;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.search.domain.RoadMatcher.MatchPoint;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadPiece.Point;

/**
 * 길 맞추기 시험용 가상 동네와 지어낸 걸음 (008 T009). 좌표는 기준점에서 동쪽, 북쪽으로 몇 m인지로 적는다.
 */
final class RoadTestFixtures {

	static final double ORIGIN_LAT = 37.5;

	static final double ORIGIN_LNG = 127.03;

	static final OffsetDateTime START = OffsetDateTime.of(2026, 12, 23, 14, 0, 0, 0, ZoneOffset.ofHours(9));

	/** 동서로 400m인 골목. */
	static final long LONG_ALLEY = 1;

	/** 긴 골목의 200m 자리에서 북쪽으로 갈라지는 길. */
	static final long SIDE_STREET = 2;

	private static final double M_PER_DEG = Math.toRadians(1) * 6_371_000.0;

	private static final double M_PER_LNG_DEG = M_PER_DEG * Math.cos(Math.toRadians(ORIGIN_LAT));

	private RoadTestFixtures() {
	}

	/** 긴 골목 하나와 갈림길 세 개. */
	static RoadStore longAlley() {
		return new MemoryRoads(street(LONG_ALLEY, at(0, 0), at(200, 0), at(400, 0)),
				street(SIDE_STREET, at(200, 0), at(200, 150)), street(3, at(0, 0), at(0, 150)),
				street(4, at(400, 0), at(400, -150)));
	}

	/** 12m 떨어진 나란한 두 골목(1, 2)과 양 끝을 잇는 길. */
	static RoadStore twoParallelAlleys() {
		return new MemoryRoads(street(1, at(0, 0), at(300, 0)), street(2, at(0, 12), at(300, 12)),
				street(3, at(0, -60), at(0, 0), at(0, 12), at(0, 60)),
				street(4, at(300, -60), at(300, 0), at(300, 12), at(300, 60)));
	}

	/** 한 변이 240m인 빈 공원과 둘레 골목 네 개. */
	static RoadStore park() {
		return new MemoryRoads(street(1, at(0, 0), at(240, 0)), street(2, at(240, 0), at(240, 240)),
				street(3, at(240, 240), at(0, 240)), street(4, at(0, 240), at(0, 0)));
	}

	static double[] at(double eastM, double northM) {
		return new double[] { eastM, northM };
	}

	static double eastOf(Point p) {
		return (p.lng() - ORIGIN_LNG) * M_PER_LNG_DEG;
	}

	static Point toPoint(double eastM, double northM) {
		return new Point(ORIGIN_LAT + northM / M_PER_DEG, ORIGIN_LNG + eastM / M_PER_LNG_DEG);
	}

	/** 꼭짓점마다 갈림길로 보고 20m 이하로 나눈다. */
	static List<RoadPiece> street(long id, double[]... corners) {
		List<RoadPiece> pieces = new ArrayList<>();
		for (int i = 1; i < corners.length; i++) {
			double[] from = corners[i - 1];
			double[] to = corners[i];
			int count = (int) Math.ceil(Math.hypot(to[0] - from[0], to[1] - from[1]) / 20.0);
			for (int n = 0; n < count; n++) {
				double[] a = between(from, to, (double) n / count);
				double[] b = between(from, to, (double) (n + 1) / count);
				pieces.add(new RoadPiece(id + "-" + pieces.size(), Kind.ALLEY, node(a), node(b), id, null,
						List.of(toPoint(a[0], a[1]), toPoint(b[0], b[1]))));
			}
		}
		return pieces;
	}

	/** 오차 없이 걷는 걸음. 3초마다 3.6m씩 간다. */
	static List<MatchPoint> walk(OffsetDateTime start, double[]... corners) {
		return noisyWalk(null, 0, start, corners);
	}

	/** 한쪽으로 쏠렸다가 천천히 바뀌는 오차와 그때그때 튀는 오차를 섞는다. */
	static List<MatchPoint> noisyWalk(Random random, double errorM, OffsetDateTime start, double[]... corners) {
		List<Point> path = new ArrayList<>();
		for (double[] corner : corners) {
			path.add(toPoint(corner[0], corner[1]));
		}
		return noisyWalk(random, errorM, start, path);
	}

	static List<MatchPoint> noisyWalk(Random random, double errorM, OffsetDateTime start, List<Point> path) {
		double stepSeconds = 3.0;
		double stepM = stepSeconds * 1.2;
		double keep = Math.exp(-stepSeconds / 40.0);
		double slow = errorM * 0.9;
		double fast = errorM * 0.44;
		double driftEast = noise(random, slow);
		double driftNorth = noise(random, slow);
		List<MatchPoint> points = new ArrayList<>();
		double walked = 0;
		double next = 0;
		for (int i = 1; i < path.size(); i++) {
			Point from = path.get(i - 1);
			Point to = path.get(i);
			double length = TrackEvaluator.haversineMeters(from.lat(), from.lng(), to.lat(), to.lng());
			while (length > 0 && next <= walked + length) {
				double t = (next - walked) / length;
				driftEast = keep * driftEast + noise(random, slow * Math.sqrt(1 - keep * keep));
				driftNorth = keep * driftNorth + noise(random, slow * Math.sqrt(1 - keep * keep));
				double east = driftEast + noise(random, fast);
				double north = driftNorth + noise(random, fast);
				double accuracy = (errorM == 0) ? 5.0 : Math.max(3.0, 1.5 * errorM * Math.exp(noise(random, 0.25)));
				points.add(new MatchPoint(from.lat() + (to.lat() - from.lat()) * t + north / M_PER_DEG,
						from.lng() + (to.lng() - from.lng()) * t + east / M_PER_LNG_DEG, accuracy,
						start.plusSeconds((long) (points.size() * stepSeconds))));
				next += stepM;
			}
			walked += length;
		}
		return points;
	}

	private static double noise(Random random, double sigma) {
		return (random == null || sigma == 0) ? 0 : random.nextGaussian() * sigma;
	}

	private static double[] between(double[] a, double[] b, double t) {
		return new double[] { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t };
	}

	private static String node(double[] p) {
		return Math.round(p[0]) + "," + Math.round(p[1]);
	}

	/** 메모리에 둔 길. {@code eastLimitM}보다 동쪽은 자료가 없는 지역이다. */
	record MemoryRoads(List<RoadPiece> pieces, double eastLimitM) implements RoadStore {

		@SafeVarargs
		MemoryRoads(List<RoadPiece>... streets) {
			this(java.util.Arrays.stream(streets).flatMap(List::stream).toList(), Double.POSITIVE_INFINITY);
		}

		@Override
		public Optional<String> version() {
			return Optional.of("20260101-1");
		}

		@Override
		public boolean covers(double lat, double lng) {
			return eastOf(new Point(lat, lng)) <= this.eastLimitM;
		}

		@Override
		public Map<String, RoadPiece> findByIds(Collection<String> ids, Collection<Point> around) {
			return this.pieces.stream()
				.filter((piece) -> ids.contains(piece.id()))
				.collect(Collectors.toMap(RoadPiece::id, Function.identity()));
		}

		@Override
		public List<RoadPiece> findNear(double lat, double lng, double radiusM) {
			return this.pieces.stream()
				.filter((piece) -> piece.path()
					.stream()
					.anyMatch((p) -> TrackEvaluator.haversineMeters(lat, lng, p.lat(), p.lng()) <= radiusM + 20))
				.sorted(Comparator.comparing(RoadPiece::id))
				.toList();
		}

	}

}
