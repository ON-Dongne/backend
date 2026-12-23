package com.ondongne.push.api.dto;

import com.ondongne.push.application.PushDeviceService.Registration;

/**
 * 알림 켜기와 바꾸기. 좌표를 받는 칸이 없다 (FR-003). 값 확인은 횟수 제한 다음에 서비스가 한다.
 */
public record PushSubscriptionRequest(String endpoint, Keys keys, String regionCode, String regionName,
		Integer radiusKm) {

	public Registration toRegistration() {
		return new Registration(this.endpoint, (this.keys != null) ? this.keys.p256dh() : null,
				(this.keys != null) ? this.keys.auth() : null, this.regionCode, this.regionName, this.radiusKm);
	}

	@Override
	public String toString() {
		return "PushSubscriptionRequest[***]";
	}

	public record Keys(String p256dh, String auth) {

		@Override
		public String toString() {
			return "Keys[***]";
		}

	}

}
