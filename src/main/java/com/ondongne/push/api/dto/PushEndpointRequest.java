package com.ondongne.push.api.dto;

/**
 * 상태 조회와 끄기. 알림 주소는 경로나 쿼리에 넣지 않고 본문으로만 받는다.
 */
public record PushEndpointRequest(String endpoint) {

	@Override
	public String toString() {
		return "PushEndpointRequest[***]";
	}

}
