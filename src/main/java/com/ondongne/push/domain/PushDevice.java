package com.ondongne.push.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 알림을 켠 휴대폰 (007 data-model.md 1장). 로그인 계정이나 수색 기록과 잇는 값이 없다.
 *
 * @param endpoint 알림 주소. 이 값으로 알림을 보낼 수 있으므로 응답과 로그에 내보내지 않는다
 * @param regionLat 동의 대표 지점. 휴대폰의 위치가 아니다
 * @param regionSetAt 지금의 동네와 거리를 정한 시각. 같은 값으로 다시 등록하면 바뀌지 않는다
 */
public record PushDevice(long id, String endpointHash, String endpoint, String p256dh, String auth, String regionCode,
		String regionName, BigDecimal regionLat, BigDecimal regionLng, int radiusKm, boolean demoDevice,
		OffsetDateTime regionSetAt) {

	/** 알림 주소와 동네가 로그에 섞이지 않게 번호만 보인다. */
	@Override
	public String toString() {
		return "PushDevice[id=" + this.id + "]";
	}

}
