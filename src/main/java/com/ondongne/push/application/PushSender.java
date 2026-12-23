package com.ondongne.push.application;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.push.domain.PushDelivery;
import com.ondongne.push.domain.PushDelivery.Reached;
import com.ondongne.push.domain.PushGateway;
import com.ondongne.push.domain.PushGateway.Message;
import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.domain.PushGateway.Result;
import com.ondongne.push.domain.PushGateway.Target;
import com.ondongne.push.domain.PushKind;
import com.ondongne.push.infra.PushAlertRepository;
import com.ondongne.push.infra.PushDeliveryRepository;
import com.ondongne.push.infra.PushDeviceRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보낼 것을 꺼내 보내고 결과를 적는다 (007 research.md 8장). 전달 서비스를 기다리는 동안에는 DB 연결을 잡지 않는다.
 */
@Component
public class PushSender {

	private static final Logger log = LoggerFactory.getLogger(PushSender.class);

	static final int BATCH = 64;

	private static final int PARALLEL = 16;

	private static final Duration FIRST_RETRY = Duration.ofSeconds(5);

	private static final Duration MAX_RETRY = Duration.ofMinutes(30);

	private final AlertQueryService alertQueryService;

	private final PushDeliveryRepository deliveries;

	private final PushAlertRepository alerts;

	private final PushDeviceRepository devices;

	private final PushMessageComposer composer;

	private final PushGateway gateway;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final ExecutorService pool = Executors.newFixedThreadPool(PARALLEL,
			new CustomizableThreadFactory("push-send-"));

	public PushSender(AlertQueryService alertQueryService, PushDeliveryRepository deliveries,
			PushAlertRepository alerts, PushDeviceRepository devices, PushMessageComposer composer, PushGateway gateway,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.deliveries = deliveries;
		this.alerts = alerts;
		this.devices = devices;
		this.composer = composer;
		this.gateway = gateway;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	@PreDestroy
	void stop() {
		this.pool.shutdownNow();
	}

	/**
	 * 한 묶음을 보낸다.
	 * @return 묶음이 꽉 차서 바로 더 보내야 하면 {@code true}
	 */
	public boolean sendDue() {
		Tallies tallies = new Tallies();
		for (PushDelivery expired : this.deliveries.findExpired(now())) {
			giveUp(expired, tallies);
		}
		List<Long> joinable = this.deliveries.findAlertIdsWaiting()
			.stream()
			.filter(this.alertQueryService::isJoinable)
			.toList();
		List<PushDelivery> due = this.deliveries.findDue(now(), joinable, BATCH);
		Map<PushDelivery, Future<Result>> calls = new LinkedHashMap<>();
		compose(due).forEach((delivery, message) -> calls.put(delivery, this.pool.submit(() -> this.gateway
			.send(new Target(delivery.device().endpoint(), delivery.device().p256dh(), delivery.device().auth()),
					message))));
		calls.forEach((delivery, call) -> record(delivery, await(call), tallies));
		tallies.log();
		return due.size() == BATCH;
	}

	/** 서명 키를 뺀 서버에서도 해제한 지 하루가 지난 기록은 남기지 않는다(FR-017). */
	public void dropUnsentReleases() {
		this.deliveries.deleteExpiredReleases(now());
	}

	/** 보내기 직전의 경보로 글을 만든다. 그 사이 공개가 끝난 경보의 알림은 다음 차례에 다시 본다. */
	private Map<PushDelivery, Message> compose(List<PushDelivery> due) {
		Map<PushDelivery, Message> messages = new LinkedHashMap<>();
		Map<Long, List<Long>> incidents = new HashMap<>();
		Map<Long, Alert> visible = due.stream().anyMatch((delivery) -> delivery.pending() == PushKind.ALERT)
				? this.alertQueryService.listPublicWithDetails()
					.stream()
					.collect(Collectors.toMap(Alert::getId, Function.identity()))
				: Map.of();
		for (PushDelivery delivery : due) {
			switch (delivery.pending()) {
				case RELEASED -> messages.put(delivery, this.composer.released(delivery, incidents
					.computeIfAbsent(delivery.alertId(), this.alertQueryService::findAlertIdsInSameIncident)));
				case HIDDEN -> messages.put(delivery, this.composer.hidden(delivery));
				case ALERT -> {
					Alert alert = visible.get(delivery.alertId());
					if (alert != null) {
						messages.put(delivery, this.composer.alert(delivery, alert));
					}
				}
			}
		}
		return messages;
	}

	private static Result await(Future<Result> call) {
		try {
			return call.get();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return Result.of(Outcome.UNKNOWN);
		}
		catch (ExecutionException ex) {
			log.warn("push send failed type={}", ex.getCause().getClass().getSimpleName());
			return Result.of(Outcome.UNKNOWN);
		}
	}

	private void record(PushDelivery delivery, Result result, Tallies tallies) {
		boolean released = delivery.pending() == PushKind.RELEASED;
		switch (result.outcome()) {
			case ACCEPTED -> this.transaction.executeWithoutResult((status) -> {
				// 해제 알림은 받은 즉시 기록을 지운다(FR-014)
				boolean changed = released ? this.deliveries.delete(delivery) : this.deliveries.finish(delivery);
				if (changed) {
					count(delivery, true);
					tallies.of(delivery).sent++;
				}
			});
			case GONE -> this.transaction.executeWithoutResult((status) -> {
				if (this.devices.deleteById(delivery.device().id())) {
					count(delivery, false);
					tallies.of(delivery).removed++;
				}
			});
			case REJECTED, UNKNOWN -> {
				this.deliveries.retryAt(delivery, now().plus(retryAfter(delivery, result)),
						result.outcome() == Outcome.UNKNOWN);
				tallies.of(delivery).failed++;
			}
		}
	}

	/** 5초부터 두 배씩, 30분까지 늘린다. 전달 서비스가 더 기다리라고 하면 그것을 따른다. */
	static Duration retryAfter(PushDelivery delivery, Result result) {
		Duration wait = (delivery.attempts() >= 9) ? MAX_RETRY : FIRST_RETRY.multipliedBy(1L << delivery.attempts());
		return (result.retryAfter() != null && result.retryAfter().compareTo(wait) > 0) ? result.retryAfter() : wait;
	}

	private void giveUp(PushDelivery delivery, Tallies tallies) {
		boolean keep = delivery.pending() == PushKind.HIDDEN
				|| (delivery.pending() == PushKind.ALERT && delivery.reached() != Reached.NO);
		this.transaction.executeWithoutResult((status) -> {
			if (keep ? this.deliveries.giveUp(delivery) : this.deliveries.delete(delivery)) {
				count(delivery, false);
				tallies.of(delivery).gaveUp++;
			}
		});
	}

	/** 숨긴 뒤의 문구는 관리자 화면에 보이지 않아 세지 않는다. */
	private void count(PushDelivery delivery, boolean sent) {
		if (delivery.pending() == PushKind.HIDDEN) {
			return;
		}
		boolean released = delivery.pending() == PushKind.RELEASED;
		if (sent) {
			this.alerts.addSent(delivery.alertId(), released);
		}
		else {
			this.alerts.addFailed(delivery.alertId(), released);
		}
	}

	private OffsetDateTime now() {
		return OffsetDateTime.now(this.clock);
	}

	/** 경보와 종류마다 한 줄. 휴대폰, 동네, 글은 적지 않는다(FR-020). */
	private static final class Tallies {

		private final long startedAt = System.nanoTime();

		private final Map<List<Object>, Tally> values = new LinkedHashMap<>();

		private Tally of(PushDelivery delivery) {
			return this.values.computeIfAbsent(List.of(delivery.alertId(), delivery.pending()), (key) -> new Tally());
		}

		private void log() {
			long elapsedMs = Duration.ofNanos(System.nanoTime() - this.startedAt).toMillis();
			this.values.forEach((key, tally) -> PushSender.log.info(
					"push alert alertId={} kind={} sent={} failed={} gaveUp={} removed={} elapsedMs={}", key.get(0),
					key.get(1), tally.sent, tally.failed, tally.gaveUp, tally.removed, elapsedMs));
		}

	}

	private static final class Tally {

		private int sent;

		private int failed;

		private int gaveUp;

		private int removed;

	}

}
