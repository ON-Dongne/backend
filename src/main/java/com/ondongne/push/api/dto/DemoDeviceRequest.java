package com.ondongne.push.api.dto;

/**
 * 시연 휴대폰 등록과 풀기.
 */
public record DemoDeviceRequest(String endpoint, Boolean demoDevice) {

	@Override
	public String toString() {
		return "DemoDeviceRequest[***]";
	}

}
