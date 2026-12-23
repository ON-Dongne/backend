package com.ondongne.push.config;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.ondongne.push.application.PushPlanner;
import com.ondongne.push.application.PushSender;
import com.ondongne.push.application.RegisterLimiter;
import com.ondongne.push.infra.VapidSigner;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;

/**
 * 알림 전용 스레드 하나로 {@code ondongne.push.poll-interval}마다 경보를 보고 알림을 보낸다 (007 research.md 6장). 느린 전달
 * 서비스를 기다리는 동안 수집과 파기를 막지 않게 스프링의 공용 스케줄러를 쓰지 않는다. 서명 키가 없으면 보내지 않고, 해제한 지
 * 하루가 지난 기록만 지운다.
 */
@Component
@ConditionalOnProperty(prefix = "ondongne.push", name = "scheduler-enabled", havingValue = "true",
		matchIfMissing = true)
public class PushWorker {

	private static final Logger log = LoggerFactory.getLogger(PushWorker.class);

	/** 보내기 하나가 5초까지 걸릴 수 있다. */
	private static final long STOP_WAIT_SECONDS = 25;

	private final PushPlanner planner;

	private final PushSender sender;

	private final RegisterLimiter limiter;

	private final VapidSigner signer;

	private final PushProperties properties;

	private final ScheduledExecutorService thread = Executors
		.newSingleThreadScheduledExecutor(new CustomizableThreadFactory("push-worker-"));

	private volatile boolean stopping;

	public PushWorker(PushPlanner planner, PushSender sender, RegisterLimiter limiter, VapidSigner signer,
			PushProperties properties) {
		this.planner = planner;
		this.sender = sender;
		this.limiter = limiter;
		this.signer = signer;
		this.properties = properties;
	}

	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		long interval = this.properties.getPollInterval().toMillis();
		this.thread.scheduleWithFixedDelay(this::runOnce, interval, interval, TimeUnit.MILLISECONDS);
	}

	@PreDestroy
	public void stop() throws InterruptedException {
		this.stopping = true;
		this.thread.shutdown();
		if (!this.thread.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
			this.thread.shutdownNow();
		}
	}

	/** 한 단계가 실패해도 나머지를 한다. 보낼 것이 더 있으면 쉬지 않고 이어서 한다. */
	void runOnce() {
		if (!this.signer.enabled()) {
			step("released", this.planner::planReleased);
			step("clean", this.sender::dropUnsentReleases);
			return;
		}
		step("limiter", this.limiter::evictExpired);
		boolean more = true;
		while (more && !this.stopping) {
			step("released", this.planner::planReleased);
			step("hidden", this.planner::planHidden);
			step("alerts", this.planner::planAlerts);
			more = stepMore("send", this.sender::sendDue);
		}
	}

	private static void step(String name, Runnable work) {
		stepMore(name, () -> {
			work.run();
			return false;
		});
	}

	/** 예외의 글에는 휴대폰 정보가 들어 있을 수 있어 이름만 남긴다. */
	private static boolean stepMore(String name, BooleanSupplier work) {
		try {
			return work.getAsBoolean();
		}
		catch (RuntimeException ex) {
			log.warn("push step failed step={} error={}", name, ex.getClass().getSimpleName());
			return false;
		}
	}

}
