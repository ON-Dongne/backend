package com.ondongne.search.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;

/**
 * 순수 Java 17 Geohash 인코더/디코더 및 10m 선형 보간 유틸리티.
 * 밀집도 집계 해상도는 precision 8 (위도 37.5N 기준 약 38.2m x 19.1m)로 고정한다.
 */
public final class Geohash {

	public static final int PRECISION = 8;

	public static final double SAMPLE_INTERVAL_M = 10.0;

	private static final String BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";

	private static final int[] BITS = { 16, 8, 4, 2, 1 };

	private static final int[] DECODE_MAP = new int[128];

	static {
		for (int i = 0; i < DECODE_MAP.length; i++) {
			DECODE_MAP[i] = -1;
		}
		for (int i = 0; i < BASE32.length(); i++) {
			DECODE_MAP[BASE32.charAt(i)] = i;
		}
	}

	private Geohash() {
	}

	/**
	 * 좌표를 Geohash precision 8 문자열로 인코딩한다.
	 */
	public static String encode8(double lat, double lng) {
		return encode(lat, lng, PRECISION);
	}

	/**
	 * 좌표를 지정된 정밀도의 Geohash 문자열로 인코딩한다.
	 */
	public static String encode(double lat, double lng, int precision) {
		double minLat = -90.0;
		double maxLat = 90.0;
		double minLng = -180.0;
		double maxLng = 180.0;
		boolean evenBit = true;
		int bit = 0;
		int ch = 0;
		StringBuilder sb = new StringBuilder(precision);

		while (sb.length() < precision) {
			if (evenBit) {
				double mid = (minLng + maxLng) / 2.0;
				if (lng >= mid) {
					ch |= BITS[bit];
					minLng = mid;
				}
				else {
					maxLng = mid;
				}
			}
			else {
				double mid = (minLat + maxLat) / 2.0;
				if (lat >= mid) {
					ch |= BITS[bit];
					minLat = mid;
				}
				else {
					maxLat = mid;
				}
			}
			evenBit = !evenBit;
			if (bit < 4) {
				bit++;
			}
			else {
				sb.append(BASE32.charAt(ch));
				bit = 0;
				ch = 0;
			}
		}
		return sb.toString();
	}

	/**
	 * Geohash 문자열을 경계 사각형(south, west, north, east)으로 디코딩한다.
	 */
	public static Bounds decodeBounds(String geohash) {
		if (geohash == null || geohash.isEmpty()) {
			throw new IllegalArgumentException("geohash must not be empty");
		}
		double minLat = -90.0;
		double maxLat = 90.0;
		double minLng = -180.0;
		double maxLng = 180.0;
		boolean evenBit = true;

		for (int i = 0; i < geohash.length(); i++) {
			char c = geohash.charAt(i);
			if (c >= DECODE_MAP.length || DECODE_MAP[c] < 0) {
				throw new IllegalArgumentException("invalid geohash character");
			}
			int cd = DECODE_MAP[c];
			for (int bit : BITS) {
				if (evenBit) {
					double mid = (minLng + maxLng) / 2.0;
					if ((cd & bit) != 0) {
						minLng = mid;
					}
					else {
						maxLng = mid;
					}
				}
				else {
					double mid = (minLat + maxLat) / 2.0;
					if ((cd & bit) != 0) {
						minLat = mid;
					}
					else {
						maxLat = mid;
					}
				}
				evenBit = !evenBit;
			}
		}
		return new Bounds(minLat, minLng, maxLat, maxLng);
	}

	/**
	 * 같은 segment_no 내 연속 유효 지점 사이를 10m 간격으로 선형 보간해 방문 Geohash-8 셀 집합을 모은다.
	 * 단절된 서로 다른 segment 사이는 절대 연결하지 않는다.
	 */
	public static Set<String> collectVisitedCells(List<List<AcceptedSegmentPoint>> segments) {
		Set<String> cells = new LinkedHashSet<>();
		if (segments == null || segments.isEmpty()) {
			return cells;
		}
		for (List<AcceptedSegmentPoint> segment : segments) {
			if (segment == null || segment.isEmpty()) {
				continue;
			}
			AcceptedSegmentPoint first = segment.get(0);
			cells.add(encode8(first.lat(), first.lng()));
			for (int i = 1; i < segment.size(); i++) {
				AcceptedSegmentPoint prev = segment.get(i - 1);
				AcceptedSegmentPoint curr = segment.get(i);
				double distM = TrackEvaluator.haversineMeters(prev.lat(), prev.lng(), curr.lat(), curr.lng());
				int steps = Math.max(1, (int) Math.ceil(distM / SAMPLE_INTERVAL_M));
				for (int step = 1; step <= steps; step++) {
					double t = (double) step / steps;
					double lat = prev.lat() + (curr.lat() - prev.lat()) * t;
					double lng = prev.lng() + (curr.lng() - prev.lng()) * t;
					cells.add(encode8(lat, lng));
				}
			}
		}
		return cells;
	}

	/**
	 * 진행 중({@code ACTIVE}) 수색 세션에서 실시간 위치 추적을 방지하기 위해 공개 가능한 Geohash-8 셀만 고른다.
	 *
	 * <p>모든 세그먼트를 시간 순으로 훑으며 10m 선형 보간 스텝마다 {@code (cellHash, sampleTime)}을 내보내고,
	 * 최근 방문 순 {@link LinkedHashMap}에 셀별 이탈 시각({@code null}은 현재 점유 중)을 기록한다.
	 * 재방문한 셀은 맵 끝으로 옮기고 이탈 시각을 {@code null}로 초기화한다.
	 * 마지막 {@code tailExcludeCount}개의 고유 셀을 무조건 제외한 뒤, 나머지 중
	 * {@code departedAt + departureDelay <= now}를 만족하는 셀만 반환한다.
	 */
	public static Set<String> collectEligibleActiveCells(List<List<AcceptedSegmentPoint>> segments,
			OffsetDateTime now, Duration departureDelay, int tailExcludeCount) {
		Objects.requireNonNull(now, "now must not be null");
		Objects.requireNonNull(departureDelay, "departureDelay must not be null");
		if (segments == null || segments.isEmpty()) {
			return Set.of();
		}

		LinkedHashMap<String, OffsetDateTime> departedAtByCell = new LinkedHashMap<>();
		String currentCell = null;

		for (List<AcceptedSegmentPoint> segment : segments) {
			if (segment == null || segment.isEmpty()) {
				continue;
			}
			AcceptedSegmentPoint first = segment.get(0);
			currentCell = recordCellTransition(departedAtByCell, currentCell, encode8(first.lat(), first.lng()),
					first.recordedAt());
			for (int i = 1; i < segment.size(); i++) {
				AcceptedSegmentPoint prev = segment.get(i - 1);
				AcceptedSegmentPoint curr = segment.get(i);
				double distM = TrackEvaluator.haversineMeters(prev.lat(), prev.lng(), curr.lat(), curr.lng());
				int steps = Math.max(1, (int) Math.ceil(distM / SAMPLE_INTERVAL_M));
				long deltaNanos = Duration.between(prev.recordedAt().toInstant(), curr.recordedAt().toInstant())
					.toNanos();
				for (int step = 1; step <= steps; step++) {
					double t = (double) step / steps;
					double lat = prev.lat() + (curr.lat() - prev.lat()) * t;
					double lng = prev.lng() + (curr.lng() - prev.lng()) * t;
					OffsetDateTime sampleTime = (step == steps || deltaNanos <= 0L) ? curr.recordedAt()
							: prev.recordedAt().plusNanos(Math.round(deltaNanos * t));
					currentCell = recordCellTransition(departedAtByCell, currentCell, encode8(lat, lng), sampleTime);
				}
			}
		}

		int exclude = Math.max(0, tailExcludeCount);
		if (departedAtByCell.size() <= exclude) {
			return Set.of();
		}

		int eligibleLimit = departedAtByCell.size() - exclude;
		Instant nowInstant = now.toInstant();
		Set<String> eligible = new LinkedHashSet<>();
		int index = 0;
		for (Map.Entry<String, OffsetDateTime> entry : departedAtByCell.entrySet()) {
			if (index >= eligibleLimit) {
				break;
			}
			OffsetDateTime departedAt = entry.getValue();
			if (departedAt != null && !departedAt.toInstant().plus(departureDelay).isAfter(nowInstant)) {
				eligible.add(entry.getKey());
			}
			index++;
		}
		return eligible;
	}

	private static String recordCellTransition(LinkedHashMap<String, OffsetDateTime> departedAtByCell,
			String currentCell, String cell, OffsetDateTime sampleTime) {
		if (currentCell == null) {
			departedAtByCell.put(cell, null);
			return cell;
		}
		if (!cell.equals(currentCell)) {
			departedAtByCell.put(currentCell, sampleTime);
			departedAtByCell.remove(cell);
			departedAtByCell.put(cell, null);
			return cell;
		}
		return currentCell;
	}

	public record Bounds(double south, double west, double north, double east) {

		public double centerLat() {
			return (this.south + this.north) / 2.0;
		}

		public double centerLng() {
			return (this.west + this.east) / 2.0;
		}

	}

}
