package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.alert.domain.AlertSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * 공공 출처 수집 스케줄 (research 1-3, FR-012). 두 출처를 서로 다른 작업·스레드로 돌려 한쪽이 느리거나 실패해도 다른 쪽을 막지
 * 않는다. 작업은 끝난 뒤 주기만큼 쉬고 다시 돈다(fixed delay). {@code ondongne.sync.enabled=false}면 이 설정 자체가 올라오지
 * 않는다. 호출 기록 보관 정리는 하루 한 번 한다.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "ondongne.sync", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SyncScheduler implements SchedulingConfigurer {

	private static final Logger log = LoggerFactory.getLogger(SyncScheduler.class);

	private final SyncProperties properties;

	private final Map<AlertSource, SourceCollector> collectors;

	private final SyncCallCleanup cleanup;

	private final ExpiryChecker expiryChecker;

	private final Clock clock;

	/** 수집기가 아직 하나도 없어도 올라오도록 {@link ObjectProvider}로 받는다. */
	public SyncScheduler(SyncProperties properties, ObjectProvider<SourceCollector> collectors,
			SyncCallCleanup cleanup, ExpiryChecker expiryChecker, Clock clock) {
		this.properties = properties;
		this.collectors = collectors.orderedStream()
			.collect(Collectors.toMap(SourceCollector::source, Function.identity(), (a, b) -> a,
					() -> new EnumMap<>(AlertSource.class)));
		this.cleanup = cleanup;
		this.expiryChecker = expiryChecker;
		this.clock = clock;
	}

	@Override
	public void configureTasks(ScheduledTaskRegistrar registrar) {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(3);
		scheduler.setThreadNamePrefix("sync-");
		scheduler.initialize();
		registrar.setTaskScheduler(scheduler);

		registrar.addFixedDelayTask(() -> run(AlertSource.DISASTER_SMS), this.properties.getDisasterSms().getInterval());
		registrar.addFixedDelayTask(() -> run(AlertSource.SAFE182), this.properties.getSafe182().getInterval());
		registrar.addFixedDelayTask(this::purge, SyncCallCleanup.INTERVAL);
	}

	/**
	 * 한 출처를 한 번 수집한다. 먼저 표시 기한이 지난 경보를 숨긴다(T036). 예외는 여기서 끊어 다음 주기와 다른 출처에 번지지 않게
	 * 한다.
	 */
	void run(AlertSource source) {
		try {
			this.expiryChecker.hideExpired(OffsetDateTime.now(this.clock));
		}
		catch (RuntimeException ex) {
			log.warn("alert expiry failed type={}", ex.getClass().getSimpleName());
		}
		SourceCollector collector = this.collectors.get(source);
		if (collector == null) {
			log.debug("sync skipped: no collector for {}", source);
			return;
		}
		try {
			collector.collect();
		}
		catch (RuntimeException ex) {
			log.warn("sync collector failed source={} type={}", source, ex.getClass().getSimpleName());
		}
	}

	void purge() {
		try {
			this.cleanup.purge();
		}
		catch (RuntimeException ex) {
			log.warn("sync call purge failed type={}", ex.getClass().getSimpleName());
		}
	}

}
