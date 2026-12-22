package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.sync.CollectorSupport.Tally;
import com.ondongne.alert.sync.infra.DisasterSmsClient;
import com.ondongne.alert.sync.infra.DisasterSmsClient.DisasterSmsMessage;
import com.ondongne.alert.sync.infra.SourceErrorException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 긴급재난문자 수집기 (tasks T023). 오늘 문자를 받아 실종경보만 가려내 등록한다. 직전 성공 조회 시각 이후 문자만 다루되,
 * 출처의 등록 지연에 대비해 10분을 겹쳐 받는다(같은 일련번호는 한 경보다). 문자 경보는 누락을 세지 않는다(FR-018).
 */
@Component
public class DisasterSmsCollector implements SourceCollector {

	private static final Logger log = LoggerFactory.getLogger(DisasterSmsCollector.class);

	/** 직전 성공 조회와 겹쳐 받는 시간. */
	static final Duration OVERLAP = Duration.ofMinutes(10);

	private final DisasterSmsClient client;

	private final MissingAlertFilter filter;

	private final CollectedAlertUpserter upserter;

	private final SyncCallRecorder recorder;

	private final SourceStateService sourceStateService;

	private final SyncProperties properties;

	private final Clock clock;

	public DisasterSmsCollector(DisasterSmsClient client, MissingAlertFilter filter, CollectedAlertUpserter upserter,
			SyncCallRecorder recorder, SourceStateService sourceStateService, SyncProperties properties, Clock clock) {
		this.client = client;
		this.filter = filter;
		this.upserter = upserter;
		this.recorder = recorder;
		this.sourceStateService = sourceStateService;
		this.properties = properties;
		this.clock = clock;
	}

	@Override
	public AlertSource source() {
		return AlertSource.DISASTER_SMS;
	}

	@Override
	public void collect() {
		if (!this.properties.getDisasterSms().hasKey()) {
			this.recorder.skippedNoKey(source());
			return;
		}
		OffsetDateTime started = this.recorder.now();
		try {
			OffsetDateTime lastSuccess = this.sourceStateService.get(source()).getLastSuccessAt();
			DisasterSmsClient.Fetched fetched = this.client
				.fetch((lastSuccess != null) ? lastSuccess.minus(OVERLAP) : null);
			boolean verified = this.sourceStateService.isVerified(source());
			Tally tally = new Tally();
			tally.received = fetched.received();
			for (DisasterSmsMessage message : fetched.messages()) {
				if (!this.filter.isMissingAlert(message.content())) {
					continue;
				}
				tally.matched++;
				try {
					tally.add(this.upserter.upsertDisasterSms(message, verified));
				}
				catch (RuntimeException ex) {
					tally.skippedInvalid++;
					log.warn("disaster sms item skipped type={}", ex.getClass().getSimpleName());
				}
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


}
