package com.ondongne.alert.domain;

/**
 * 두 좌표 사이 직선거리(하버사인). 홈 반경 판정과 정렬에 쓴다 (spec Assumptions: 시민 위치와 마지막 목격 지점 사이
 * 직선거리).
 *
 * <p>반경 판정과 정렬은 반올림 전 값으로 하고, 응답에는 {@link #roundToTenth(double)}로 소수 첫째 자리까지만 준다.
 */
public final class GeoDistance {

	/** 지구 평균 반지름(km). */
	private static final double EARTH_RADIUS_KM = 6371.0088;

	private GeoDistance() {
	}

	/**
	 * 두 좌표 사이 직선거리(km). 반올림하지 않는다.
	 */
	public static double kilometers(double lat1, double lng1, double lat2, double lng2) {
		double dLat = Math.toRadians(lat2 - lat1);
		double dLng = Math.toRadians(lng2 - lng1);
		double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
				* Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
		double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
		return EARTH_RADIUS_KM * c;
	}

	/**
	 * 소수 첫째 자리 반올림(예: 0.44 → 0.4, 0.45 → 0.5).
	 */
	public static double roundToTenth(double kilometers) {
		return Math.round(kilometers * 10) / 10.0;
	}

}
