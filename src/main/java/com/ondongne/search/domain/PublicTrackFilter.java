package com.ondongne.search.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;

/**
 * 공개 지도에 써도 되는 위치만 고른다 (008 contracts/road-matching.md 2장). 네 단계의 차례를 바꾸지 않는다.
 */
public final class PublicTrackFilter {

	private PublicTrackFilter() {
	}

	/**
	 * @param segments 002 판정을 통과한 전체 기록
	 * @param endpointGuardM 시작점과 끝점에서 이 직선 거리 안을 가린다
	 * @param maxAccuracyM 정확도가 이보다 나쁜 위치로는 시작점과 끝점을 벗어났다고 보지 않는다
	 */
	public static PublicTrack select(List<List<AcceptedSegmentPoint>> segments, SearchSessionStatus status,
			OffsetDateTime now, Duration activeDelay, int tailCells, double endpointGuardM,
			double maxAccuracyM) {
		List<AcceptedSegmentPoint> all = segments.stream().flatMap(List::stream).toList();
		if (all.isEmpty()) {
			return new PublicTrack(List.of(), Set.of());
		}

		// 1. 시작점을 처음 벗어나기 전, 2. 끝점 안으로 마지막에 들어온 뒤
		List<AcceptedSegmentPoint> backward = new ArrayList<>(all);
		Collections.reverse(backward);
		int from = firstLeaving(all, endpointGuardM, maxAccuracyM);
		int to = all.size() - 1 - firstLeaving(backward, endpointGuardM, maxAccuracyM);

		// 3. 가리기 전 전체 기록으로 계산해야 5분 지연과 최근 칸 규칙이 느슨해지지 않는다
		Set<String> allowedCells = (status == SearchSessionStatus.ACTIVE)
				? Geohash.collectEligibleActiveCells(segments, now, activeDelay, tailCells) : null;

		// 4. 빠진 위치의 앞뒤는 잇지 않는다
		List<List<AcceptedSegmentPoint>> kept = new ArrayList<>();
		int index = 0;
		for (List<AcceptedSegmentPoint> segment : segments) {
			List<AcceptedSegmentPoint> run = new ArrayList<>();
			for (AcceptedSegmentPoint point : segment) {
				boolean visible = index >= from && index <= to && isAllowed(List.of(point), allowedCells);
				index++;
				if (!run.isEmpty()
						&& (!visible || !isAllowed(List.of(run.get(run.size() - 1), point), allowedCells))) {
					kept.add(List.copyOf(run));
					run.clear();
				}
				if (visible) {
					run.add(point);
				}
			}
			if (!run.isEmpty()) {
				kept.add(List.copyOf(run));
			}
		}
		return new PublicTrack(List.copyOf(kept), Set.copyOf(Geohash.collectVisitedCells(kept)));
	}

	/**
	 * 출발한 자리를 확실히 벗어난 첫 위치의 차례. 첫 위치가 멀리 튀었을 수 있어 믿을 만한 첫 위치에서도 함께 잰다. 벗어난 적이 없으면
	 * 목록의 크기다.
	 */
	private static int firstLeaving(List<AcceptedSegmentPoint> points, double guardM, double maxAccuracyM) {
		AcceptedSegmentPoint accurate = null;
		for (int i = 0; i < points.size(); i++) {
			AcceptedSegmentPoint point = points.get(i);
			if (point.accuracyM() > maxAccuracyM) {
				continue;
			}
			if (accurate == null) {
				accurate = point;
			}
			if (isFar(point, points.get(0), guardM) && isFar(point, accurate, guardM)) {
				return i;
			}
		}
		return points.size();
	}

	/** 위치와 그 사이가 모두 공개해도 되는 칸인지. {@code allowedCells}가 {@code null}이면 제한이 없다. */
	private static boolean isAllowed(List<AcceptedSegmentPoint> points, Set<String> allowedCells) {
		return allowedCells == null || allowedCells.containsAll(Geohash.collectVisitedCells(List.of(points)));
	}

	private static boolean isFar(AcceptedSegmentPoint point, AcceptedSegmentPoint end, double guardM) {
		return TrackEvaluator.haversineMeters(point.lat(), point.lng(), end.lat(), end.lng()) > guardM;
	}

	/**
	 * @param segments 남은 위치 묶음. 빠진 자리에서 나뉘어 있다
	 * @param publicCells 남은 위치로 만든 Geohash-8 칸
	 */
	public record PublicTrack(List<List<AcceptedSegmentPoint>> segments, Set<String> publicCells) {
	}

}
