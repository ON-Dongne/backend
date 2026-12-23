package com.ondongne.search;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.TrackEvaluator;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;

/**
 * 역삼동 표본 길을 걷는 시험용 위치. 실제로 걸은 기록이 아니다.
 */
public final class SampleWalks {

	/** 시험 경보의 마지막 목격 지점. */
	public static final double LAT = 37.5006;

	public static final double LNG = 127.0364;

	/** 목격 지점에서 약 140m 떨어진 458m짜리 골목. */
	public static final long ALLEY = 117823785L;

	/** 길 자료가 없는 곳. */
	public static final Point OUTSIDE = new Point(37.59, 127.0364);

	/** 한 번에 보낼 수 있는 위치 수. */
	private static final int BATCH = 100;

	private static final int STEP_SECONDS = 3;

	private static final double STEP_M = 3.6;

	private SampleWalks() {
	}

	/** 골목 하나를 처음부터 끝까지 잇는다. */
	public static List<Point> alley(RoadStore roads) {
		List<RoadPiece> pieces = roads.findNear(LAT, LNG, 1000)
			.stream()
			.filter((piece) -> piece.streetId() == ALLEY)
			.sorted(Comparator.comparingInt((piece) -> Integer.parseInt(piece.id().split("-")[1])))
			.toList();
		List<Point> path = new ArrayList<>();
		String node = pieces.get(0).nodeB().equals(pieces.get(1).nodeA()) || pieces.get(0).nodeB().equals(pieces.get(1).nodeB())
				? pieces.get(0).nodeA() : pieces.get(0).nodeB();
		for (RoadPiece piece : pieces) {
			List<Point> points = new ArrayList<>(piece.path());
			if (!piece.nodeA().equals(node)) {
				Collections.reverse(points);
			}
			node = piece.nodeA().equals(node) ? piece.nodeB() : piece.nodeA();
			path.addAll(points);
		}
		return path;
	}

	/** 북쪽으로 곧게 걷는다. */
	public static List<Point> north(Point from, double lengthM) {
		return List.of(from, new Point(from.lat() + lengthM / 111_195.0, from.lng()));
	}

	/** 3초마다 3.6m씩 걸은 위치. */
	public static List<AcceptedSegmentPoint> walk(List<Point> path, OffsetDateTime start) {
		List<AcceptedSegmentPoint> points = new ArrayList<>();
		double walked = 0;
		double next = 0;
		for (int i = 1; i < path.size(); i++) {
			Point from = path.get(i - 1);
			Point to = path.get(i);
			double length = TrackEvaluator.haversineMeters(from.lat(), from.lng(), to.lat(), to.lng());
			while (length > 0 && next <= walked + length) {
				double t = (next - walked) / length;
				points.add(new AcceptedSegmentPoint(round(from.lat() + (to.lat() - from.lat()) * t),
						round(from.lng() + (to.lng() - from.lng()) * t), 5.0,
						start.plusSeconds((long) points.size() * STEP_SECONDS)));
				next += STEP_M;
			}
			walked += length;
		}
		return points;
	}

	/** 위치 전송 요청 본문. 100개씩 나눈다. */
	public static List<String> bodies(List<AcceptedSegmentPoint> points) {
		List<String> bodies = new ArrayList<>();
		for (int from = 0; from < points.size(); from += BATCH) {
			List<String> rows = new ArrayList<>();
			for (int i = from; i < Math.min(points.size(), from + BATCH); i++) {
				AcceptedSegmentPoint p = points.get(i);
				rows.add("{\"clientSeq\":%d,\"lat\":%.6f,\"lng\":%.6f,\"accuracyM\":%.1f,\"recordedAt\":\"%s\"}"
					.formatted(i + 1, p.lat(), p.lng(), p.accuracyM(), p.recordedAt()));
			}
			bodies.add("{\"points\":[" + String.join(",", rows) + "]}");
		}
		return bodies;
	}

	/** DB에 저장되는 자릿수. */
	private static double round(double degrees) {
		return Math.round(degrees * 1e6) / 1e6;
	}

}
