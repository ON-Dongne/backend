package com.ondongne.push.api.dto;

/**
 * 경보마다 알림을 보낸 대수.
 *
 * @param sent 전달 서비스가 받은 대수. 휴대폰에 도착한 대수가 아니다
 * @param failed 끝내 못 보낸 대수
 * @param waiting 아직 보내는 중인 대수
 */
public record PushCountsResponse(long alertId, int sent, int failed, int waiting, int releasedSent,
		int releasedFailed) {
}
