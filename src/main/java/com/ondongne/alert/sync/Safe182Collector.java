package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.sync.CollectorSupport.Tally;
import com.ondongne.alert.sync.infra.Safe182Client;
import com.ondongne.alert.sync.infra.Safe182Client.Safe182Person;
import com.ondongne.alert.sync.infra.SourceErrorException;
import com.ondongne.common.config.TimeConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 안전Dream 수집기 (tasks T023). 최근 8일 발생분을 받아, 표시 기한(발생일 00:00 KST+7일)이 지나지 않은 건만 새로 등록하고
 * 이미 등록된 건은 기한이 지나도 확인 시각을 고친다(FR-002a, research 3-4). 정상 조회로 모든 페이지를 받은 회차만
 * {@link MissTracker}로 누락을 센다(FR-018). 실패·출처 오류 코드·일부 페이지 회차는 세지 않는다.
 */
@Component
public class Safe182Collector implements SourceCollector {

	private static final Logger log = LoggerFactory.getLogger(Safe182Collector.class);

	private final Safe182Client client;

	private final CollectedAlertUpserter upserter;

	private final MissTracker missTracker;

	private final SyncCallRecorder recorder;

	private final SourceStateService sourceStateService;

	private final SyncProperties properties;

	private final Clock clock;

	public Safe182Collector(Safe182Client client, CollectedAlertUpserter upserter, MissTracker missTracker,
			SyncCallRecorder recorder, SourceStateService sourceStateService, SyncProperties properties, Clock clock) {
		this.client = client;
		this.upserter = upserter;
		this.missTracker = missTracker;
		this.recorder = recorder;
		this.sourceStateService = sourceStateService;
		this.properties = properties;
		this.clock = clock;
	}

	@Override
	public AlertSource source() {
		return AlertSource.SAFE182;
	}

	@Override
	public void collect() {
		if (!this.properties.getSafe182().hasKey()) {
			this.recorder.skippedNoKey(source());
			return;
		}
		OffsetDateTime started = this.recorder.now();
		try {
			Safe182Client.Fetched fetched = this.client.fetchRecent();
			boolean verified = this.sourceStateService.isVerified(source());
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			Tally tally = new Tally();
			tally.received = fetched.persons().size();
			for (Safe182Person person : fetched.persons()) {
				try {
					CollectedAlertUpserter.Outcome outcome = this.upserter.upsertSafe182(person, verified,
							withinRange(person.occurredOn(), now));
					if (outcome != CollectedAlertUpserter.Outcome.OUT_OF_RANGE) {
						tally.matched++;
					}
					tally.add(outcome);
				}
				catch (RuntimeException ex) {
					tally.skippedInvalid++;
					log.warn("safe182 item skipped type={}", ex.getClass().getSimpleName());
				}
			}
			if (fetched.complete()) {
				List<String> seenIds = fetched.persons().stream().map(Safe182Person::id).filter(Objects::nonNull).toList();
				tally.missed = this.missTracker.apply(seenIds, now);
			}
			else {
				log.warn("safe182 partial response total={} received={}; miss not counted", fetched.total(),
						fetched.persons().size());
			}
			this.recorder.success(source(), started, "00", tally.counts());
		}
		catch (SourceErrorException ex) {
			this.recorder.sourceError(source(), started, ex.code());
		}
		catch (RuntimeException ex) {
			this.recorder.failure(source(), started, ex);
		}
	}

	/** 발생일 00:00 KST+7일(표시 기한)이 아직 지나지 않았다(FR-002a). */
	static boolean withinRange(LocalDate occurredOn, OffsetDateTime now) {
		if (occurredOn == null) {
			return false;
		}
		return occurredOn.plusDays(CollectedAlertUpserter.DISPLAY_DAYS)
			.atStartOfDay(TimeConfig.KST)
			.toOffsetDateTime()
			.isAfter(now);
	}

}
