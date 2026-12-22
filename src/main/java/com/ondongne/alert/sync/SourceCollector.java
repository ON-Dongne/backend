package com.ondongne.alert.sync;

import com.ondongne.alert.domain.AlertSource;

/**
 * 한 출처의 수집기. 한 번 부르면 출처를 한 번 조회하고 결과를 {@link SyncCallRecorder}로 남긴다. 예외를 밖으로 던지지 않는 것이
 * 원칙이지만, 던져도 {@link SyncScheduler}가 다음 주기를 막지 않는다. 구현은 US1(긴급재난문자, 안전Dream)에서 더한다.
 */
public interface SourceCollector {

	AlertSource source();

	void collect();

}
