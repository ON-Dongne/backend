package com.ondongne.push.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ondongne.push.domain.PushDevice;

/**
 * 이 휴대폰의 알림 상태. 꺼져 있으면 {@code enabled}만 준다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PushSubscriptionResponse(boolean enabled, String regionCode, String regionName, Integer radiusKm,
		Boolean demoDevice) {

	public static PushSubscriptionResponse on(PushDevice device) {
		return new PushSubscriptionResponse(true, device.regionCode(), device.regionName(), device.radiusKm(),
				device.demoDevice());
	}

	public static PushSubscriptionResponse off() {
		return new PushSubscriptionResponse(false, null, null, null, null);
	}

}
