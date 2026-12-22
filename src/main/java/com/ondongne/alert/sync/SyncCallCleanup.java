package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

import com.ondongne.alert.infra.SyncCallRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보관 기간(30일)이 지난 {@code sync_calls} 행을 지운다 (research 5절, data-model.md). {@link SyncScheduler}가
 * {@link #INTERVAL}마다 한 번 부른다. 수집이 꺼져 있으면({@code ondongne.sync.enabled=false}) 부르지 않는다.
 */
@Component
public class SyncCallCleanup {

	private static final Logger log = LoggerFactory.getLogger(SyncCallCleanup.class);

	/** 호출 기록 보관 기간. */
	static final Duration RETENTION = Duration.ofDays(30);

	/** 정리 주기. */
	static final Duration INTERVAL = Duration.ofDays(1);

	private final SyncCallRepository repository;

	private final Clock clock;

	public SyncCallCleanup(SyncCallRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	/** @return 지운 행 수 */
	@Transactional
	public int purge() {
		int removed = this.repository.deleteStartedBefore(OffsetDateTime.now(this.clock).minus(RETENTION));
		log.info("sync call records purged count={}", removed);
		return removed;
	}

}
