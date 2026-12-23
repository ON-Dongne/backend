package com.ondongne.search.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import com.ondongne.search.domain.RoadPiece.Point;

/**
 * 골목을 따라 걷는 합성 경로를 만든다 (008 contracts/road-matching.md 5장). 같은 길 자료와 난수면 같은 경로가 나온다.
 *
 * <p>세 명 중 두 명은 걷는 중간에 같은 줄기를 지나 5명 이상인 길이 생긴다. 나머지 가운데 세 명은 다른 줄기를 같이 지나 3~4명인
 * 길이 생긴다. 줄기 앞뒤와 그 밖의 사람은 저마다 걷는다.
 */
public final class SyntheticRoadWalks {

	/** 위치 사이 거리. */
	public static final double STEP_M = 10;

	private static final double BEFORE_STEM_RATIO = 0.25;

	private static final double STEM_RATIO = 0.4;

	/** 갈림길에서 출발하려고 더 걸어 보는 거리. */
	private static final double TO_JUNCTION_M = 40;

	private static final int SMALL_GROUP = 3;

	private static final int STEM_TRIES = 40;

	/** 시작점과 끝점이 줄기에서 이만큼 멀어야 줄기가 50m 가림에 걸리지 않는다. */
	private static final double FAR_ENOUGH_M = 80;

	private static final int END_TRIES = 8;

	private static final int MAX_PIECES = 5_000;

	private static final double JITTER_M = 1.5;

	private static final double M_PER_DEG = Math.toRadians(1) * 6_371_000.0;

	private final Map<String, List<RoadPiece>> piecesByNode = new LinkedHashMap<>();

	private final Map<String, Point> nodes = new HashMap<>();

	private final List<String> junctions;

	private final Random random;

	private SyntheticRoadWalks(List<RoadPiece> pieces, Random random) {
		this.random = random;
		for (RoadPiece piece : pieces) {
			this.piecesByNode.computeIfAbsent(piece.nodeA(), (ignored) -> new ArrayList<>()).add(piece);
			this.piecesByNode.computeIfAbsent(piece.nodeB(), (ignored) -> new ArrayList<>()).add(piece);
			this.nodes.put(piece.nodeA(), piece.path().get(0));
			this.nodes.put(piece.nodeB(), piece.path().get(piece.path().size() - 1));
		}
		List<String> connected = largestComponent();
		List<String> crossings = connected.stream().filter(this::isJunction).toList();
		this.junctions = crossings.isEmpty() ? connected : crossings;
	}

	/**
	 * 걷는 사람마다 {@code pointsPerWalker}개의 위치. 반경 안에 길 자료가 없으면 빈 목록이다.
	 */
	public static List<List<Point>> generate(RoadStore roads, Point center, double radiusM, int walkers,
			int pointsPerWalker, Random random) {
		if (!roads.covers(center.lat(), center.lng())) {
			return List.of();
		}
		List<RoadPiece> pieces = roads.findNear(center.lat(), center.lng(), radiusM)
			.stream()
			.filter((piece) -> piece.path().stream().allMatch((point) -> distance(point, center) <= radiusM))
			.toList();
		return pieces.isEmpty() ? List.of()
				: new SyntheticRoadWalks(pieces, random).walk(walkers, (pointsPerWalker - 1) * STEP_M, pointsPerWalker);
	}

	private List<List<Point>> walk(int walkers, double lengthM, int pointsPerWalker) {
		Leg mainStem = pickStem(lengthM * STEM_RATIO, Set.of());
		Leg smallStem = pickStem(lengthM * STEM_RATIO, mainStem.pieceIds());
		Set<String> stems = new HashSet<>(mainStem.pieceIds());
		stems.addAll(smallStem.pieceIds());

		List<List<Point>> walks = new ArrayList<>(walkers);
		for (int i = 0; i < walkers; i++) {
			Leg route;
			if (i % 3 != 2) {
				route = through(mainStem, stems, lengthM);
			}
			else if (i / 3 < SMALL_GROUP) {
				route = through(smallStem, stems, lengthM);
			}
			else {
				route = extend(new Leg(this.junctions.get(this.random.nextInt(this.junctions.size()))), Set.of(), lengthM);
			}
			walks.add(sample(route, pointsPerWalker));
		}
		return walks;
	}

	/** 줄기를 가운데 두고 앞뒤로 저마다 걷는다. 다른 사람이 같이 걷는 줄기는 되도록 피한다. */
	private Leg through(Leg stem, Set<String> stems, double lengthM) {
		Leg route = walkAway(stem.start(), stems, lengthM * BEFORE_STEM_RATIO).reversed().join(stem);
		return route.join(walkAway(route.end(), stems, lengthM - route.lengthM()));
	}

	/** 한 번 지난 길과 {@code avoid}를 밟지 않으면서 시작과 끝이 가장 먼 줄기. */
	private Leg pickStem(double lengthM, Set<String> avoid) {
		Leg best = null;
		for (int i = 0; i < STEM_TRIES; i++) {
			Leg leg = new Leg(this.junctions.get(this.random.nextInt(this.junctions.size())));
			while (leg.lengthM() < lengthM) {
				Set<String> seen = new HashSet<>(avoid);
				seen.addAll(leg.pieceIds());
				RoadPiece next = pick(leg, seen, false);
				if (next == null) {
					break;
				}
				leg.add(next);
			}
			if (best == null || span(leg) > span(best)) {
				best = leg;
			}
		}
		return best;
	}

	/** {@code from}에서 걸어 나간다. 갈림길에서 끝나고 충분히 멀어진 첫 번째를 쓰고, 없으면 가장 멀어진 것을 쓴다. */
	private Leg walkAway(String from, Set<String> avoid, double lengthM) {
		Leg best = null;
		for (int i = 0; i < END_TRIES; i++) {
			Leg leg = extend(new Leg(from), avoid, lengthM);
			if (isJunction(leg.end()) && span(leg) >= FAR_ENOUGH_M) {
				return leg;
			}
			best = (best == null || span(leg) > span(best)) ? leg : best;
		}
		return best;
	}

	/** 이만큼 걸은 뒤 처음 만나는 갈림길까지 간다. */
	private Leg extend(Leg leg, Set<String> avoid, double lengthM) {
		while (leg.size() < MAX_PIECES && (leg.lengthM() < lengthM
				|| (!isJunction(leg.end()) && leg.lengthM() < lengthM + TO_JUNCTION_M))) {
			Set<String> seen = new HashSet<>(avoid);
			seen.addAll(leg.pieceIds());
			leg.add(pick(leg, seen, true));
		}
		return leg;
	}

	/** 안 밟은 길을 먼저 고른다. 막다른 길이 아니면 바로 되돌아가지 않는다. */
	private RoadPiece pick(Leg leg, Set<String> avoid, boolean mayRepeat) {
		RoadPiece previous = leg.last();
		List<RoadPiece> options = this.piecesByNode.get(leg.end()).stream().filter((p) -> p != previous).toList();
		List<RoadPiece> fresh = options.stream().filter((p) -> !avoid.contains(p.id())).toList();
		if (!fresh.isEmpty()) {
			return fresh.get(this.random.nextInt(fresh.size()));
		}
		if (!mayRepeat) {
			return null;
		}
		return options.isEmpty() ? previous : options.get(this.random.nextInt(options.size()));
	}

	/** 10m마다 하나씩. 사람이 길 가운데로만 걷지 않으므로 조금 흔든다. */
	private List<Point> sample(Leg route, int count) {
		List<Point> path = route.path();
		List<Point> points = new ArrayList<>(count);
		double walked = 0;
		for (int i = 1; i < path.size() && points.size() < count; i++) {
			Point from = path.get(i - 1);
			Point to = path.get(i);
			double length = distance(from, to);
			while (length > 0 && points.size() < count && points.size() * STEP_M <= walked + length) {
				double t = (points.size() * STEP_M - walked) / length;
				points.add(jitter(new Point(from.lat() + (to.lat() - from.lat()) * t,
						from.lng() + (to.lng() - from.lng()) * t)));
			}
			walked += length;
		}
		while (points.size() < count) {
			points.add(jitter(path.get(path.size() - 1)));
		}
		return points;
	}

	private Point jitter(Point point) {
		double lat = point.lat() + this.random.nextGaussian() * JITTER_M / M_PER_DEG;
		double lng = point.lng()
				+ this.random.nextGaussian() * JITTER_M / (M_PER_DEG * Math.cos(Math.toRadians(point.lat())));
		return new Point(lat, lng);
	}

	private boolean isJunction(String node) {
		return this.piecesByNode.get(node).size() >= 3;
	}

	private double span(Leg leg) {
		return distance(this.nodes.get(leg.start()), this.nodes.get(leg.end()));
	}

	private List<String> largestComponent() {
		List<String> largest = List.of();
		Set<String> seen = new HashSet<>();
		for (String start : this.piecesByNode.keySet()) {
			if (!seen.add(start)) {
				continue;
			}
			List<String> component = new ArrayList<>(List.of(start));
			for (int i = 0; i < component.size(); i++) {
				for (RoadPiece piece : this.piecesByNode.get(component.get(i))) {
					String other = other(piece, component.get(i));
					if (seen.add(other)) {
						component.add(other);
					}
				}
			}
			largest = (component.size() > largest.size()) ? component : largest;
		}
		return largest;
	}

	private static String other(RoadPiece piece, String node) {
		return piece.nodeA().equals(node) ? piece.nodeB() : piece.nodeA();
	}

	private static double distance(Point a, Point b) {
		return TrackEvaluator.haversineMeters(a.lat(), a.lng(), b.lat(), b.lng());
	}

	/** 이어진 조각과 지나는 마디. */
	private static final class Leg {

		private final List<RoadPiece> pieces = new ArrayList<>();

		private final List<String> passed = new ArrayList<>();

		private double lengthM;

		Leg(String start) {
			this.passed.add(start);
		}

		void add(RoadPiece piece) {
			this.pieces.add(piece);
			this.passed.add(other(piece, end()));
			for (int i = 1; i < piece.path().size(); i++) {
				this.lengthM += distance(piece.path().get(i - 1), piece.path().get(i));
			}
		}

		Leg join(Leg next) {
			Leg joined = new Leg(start());
			this.pieces.forEach(joined::add);
			next.pieces.forEach(joined::add);
			return joined;
		}

		Leg reversed() {
			Leg reversed = new Leg(end());
			for (int i = this.pieces.size() - 1; i >= 0; i--) {
				reversed.add(this.pieces.get(i));
			}
			return reversed;
		}

		List<Point> path() {
			List<Point> path = new ArrayList<>();
			for (int i = 0; i < this.pieces.size(); i++) {
				List<Point> points = new ArrayList<>(this.pieces.get(i).path());
				if (!this.pieces.get(i).nodeA().equals(this.passed.get(i))) {
					Collections.reverse(points);
				}
				path.addAll(points);
			}
			return path;
		}

		Set<String> pieceIds() {
			Set<String> ids = new HashSet<>();
			this.pieces.forEach((piece) -> ids.add(piece.id()));
			return ids;
		}

		RoadPiece last() {
			return this.pieces.isEmpty() ? null : this.pieces.get(this.pieces.size() - 1);
		}

		String start() {
			return this.passed.get(0);
		}

		String end() {
			return this.passed.get(this.passed.size() - 1);
		}

		double lengthM() {
			return this.lengthM;
		}

		int size() {
			return this.pieces.size();
		}

	}

}
