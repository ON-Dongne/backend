package com.ondongne.search.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 수색 이동 경로 결정적 판정기 (FR-016, FR-017, T-3).
 *
 * <p>도착 순서와 무관하게 {@code (recordedAt ASC, clientSeq ASC)} 순으로 정렬한 뒤
 * {@code 50m 초과 제외 → 60초 이상 단절 새 구간 분리 → 60초 미만 구간 내 15m/s 초과·동일 시각 점프 제외} 순서로
 * 판정하고, 단절 구간 사이는 직선 거리를 더하지 않는다.
 */
@Component
public class TrackEvaluator {

	public static final double MAX_ACCURACY_M = 50.0;

	public static final long GAP_SPLIT_MILLIS = 60_000L;

	public static final double MAX_SPEED_MPS = 15.0;

	private static final double EARTH_RADIUS_M = 6_371_000.0;

	/**
	 * 세션의 전체 위치 점을 재평가해 점별 판정 상태, 유효 구간 묶음, 누적 거리(m)를 계산한다.
	 */
	public EvaluationResult evaluate(List<RawPoint> points) {
		if (points == null || points.isEmpty()) {
			return new EvaluationResult(0, 0, 0, List.of(), List.of());
		}

		List<RawPoint> ordered = points.stream()
			.sorted(Comparator.comparing((RawPoint p) -> p.recordedAt().toInstant()).thenComparingInt(RawPoint::clientSeq))
			.toList();

		List<EvaluatedPoint> evaluated = new ArrayList<>(ordered.size());
		Map<Integer, List<AcceptedSegmentPoint>> segmentBuckets = new LinkedHashMap<>();

		RawPoint prevValid = null;
		int currentSegment = 0;
		double totalDistanceM = 0.0;
		int validCount = 0;
		int maxClientSeq = 0;

		for (RawPoint point : ordered) {
			maxClientSeq = Math.max(maxClientSeq, point.clientSeq());

			if (point.accuracyM() > MAX_ACCURACY_M) {
				evaluated.add(new EvaluatedPoint(point.pointId(), point.clientSeq(), TrackFilterStatus.REJECTED_ACCURACY,
						null));
				continue;
			}

			if (prevValid == null) {
				currentSegment = 1;
			}
			else {
				long deltaMs = Duration.between(prevValid.recordedAt().toInstant(), point.recordedAt().toInstant())
					.toMillis();
				if (deltaMs >= GAP_SPLIT_MILLIS) {
					currentSegment++;
				}
				else {
					double distM = haversineMeters(prevValid.lat(), prevValid.lng(), point.lat(), point.lng());
					if (deltaMs == 0L) {
						if (distM > 0.0) {
							evaluated.add(new EvaluatedPoint(point.pointId(), point.clientSeq(),
									TrackFilterStatus.REJECTED_SPEED, null));
							continue;
						}
					}
					else {
						double speedMps = distM / (deltaMs / 1000.0);
						if (speedMps > MAX_SPEED_MPS) {
							evaluated.add(new EvaluatedPoint(point.pointId(), point.clientSeq(),
									TrackFilterStatus.REJECTED_SPEED, null));
							continue;
						}
						totalDistanceM += distM;
					}
				}
			}

			prevValid = point;
			validCount++;
			evaluated.add(new EvaluatedPoint(point.pointId(), point.clientSeq(), TrackFilterStatus.ACCEPTED,
					currentSegment));
			segmentBuckets.computeIfAbsent(currentSegment, (ignored) -> new ArrayList<>())
				.add(new AcceptedSegmentPoint(point.lat(), point.lng(), point.accuracyM(), point.recordedAt()));
		}

		int roundedDistanceM = (int) Math.round(totalDistanceM);
		List<List<AcceptedSegmentPoint>> segments = segmentBuckets.values().stream().map(List::copyOf).toList();
		return new EvaluationResult(roundedDistanceM, validCount, maxClientSeq, List.copyOf(evaluated),
				List.copyOf(segments));
	}

	/**
	 * WGS84 구면 하버사인 거리(m).
	 */
	public static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
		if (lat1 == lat2 && lng1 == lng2) {
			return 0.0;
		}
		double dLat = Math.toRadians(lat2 - lat1);
		double dLng = Math.toRadians(lng2 - lng1);
		double radLat1 = Math.toRadians(lat1);
		double radLat2 = Math.toRadians(lat2);
		double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
				+ Math.cos(radLat1) * Math.cos(radLat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
		return 2.0 * EARTH_RADIUS_M * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
	}

	public record RawPoint(Long pointId, int clientSeq, double lat, double lng, double accuracyM,
			OffsetDateTime recordedAt) {
	}

	public record EvaluatedPoint(Long pointId, int clientSeq, TrackFilterStatus filterStatus, Integer segmentNo) {
	}

	public record AcceptedSegmentPoint(double lat, double lng, double accuracyM, OffsetDateTime recordedAt) {
	}

	public record EvaluationResult(int distanceM, int validPointCount, int lastClientSeq,
			List<EvaluatedPoint> points, List<List<AcceptedSegmentPoint>> segments) {
	}

}
