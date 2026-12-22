package com.ondongne.realtime.application;

import java.time.OffsetDateTime;

/**
 * 실시간 WebSocket 이벤트 발행 인터페이스 (C4, C6, contracts/realtime.md).
 * DB 변경 트랜잭션 내 호출 시 커밋 이후(afterCommit) 발행되어 롤백된 변경은 전송되지 않는다.
 */
public interface AlertRealtimePublisher {

	void publishDensityUpdated(long alertId);

	void publishReportUpdated(long alertId, long reportId, String action, String status, long unhandledReports);

	void publishKpiUpdated(Long alertId, long activeSearchers, long unhandledReports);

	/**
	 * 005 공식 경보 해제 확정 시 호출한다.
	 * 해당 경보 공개 구독자에게 ALERT_RELEASED를 보내고 세션을 정리하며, 관리자 채널에도 동일 신호를 전파한다.
	 */
	void publishAlertReleased(long alertId, OffsetDateTime releasedAt);

}
