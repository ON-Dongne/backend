package com.ondongne.alert.release;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.infra.AlertReleaseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 005 파기 스케줄러 (T031, research 2, FR-012). {@code ondongne.release.retry-interval}마다 다음 시도 시각이 지난 미완료 해제를
 * 골라 {@link ReleasePurgeRunner}에 한 건씩 맡긴다. 서버가 다시 시작돼도 끝나지 않은 해제는 DB에 남아 있어 이어서 진행된다.
 *
 * <p>고를 때는 번호만 읽고 잠금을 바로 놓는다. 실제 잠금은 Runner가 해제마다 {@code SKIP LOCKED}로 다시 잡으므로, 관리자 다시
 * 시도와 겹쳐도 같은 해제를 두 곳에서 돌리지 않는다. {@code ondongne.release.scheduler-enabled=false}면 올라오지 않는다.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "ondongne.release", name = "scheduler-enabled", havingValue = "true",
		matchIfMissing = true)
public class ReleasePurgeScheduler implements SchedulingConfigurer {

	private static final Logger log = LoggerFactory.getLogger(ReleasePurgeScheduler.class);

	/** 한 주기에 고르는 최대 건수. 시연 규모에서는 넉넉하다. */
	private static final int BATCH = 20;

	private final AlertReleaseRepository releaseRepository;

	private final ReleasePurgeRunner runner;

	private final ReleaseProperties properties;

	private final TransactionTemplate transaction;

	private final Clock clock;

	public ReleasePurgeScheduler(AlertReleaseRepository releaseRepository, ReleasePurgeRunner runner,
			ReleaseProperties properties, PlatformTransactionManager transactionManager, Clock clock) {
		this.releaseRepository = releaseRepository;
		this.runner = runner;
		this.properties = properties;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	@Override
	public void configureTasks(ScheduledTaskRegistrar registrar) {
		registrar.addFixedDelayTask(this::runDue, this.properties.getRetryInterval());
	}

	/** 다음 시도 시각이 지난 미완료 해제를 한 번 진행한다. */
	void runDue() {
		OffsetDateTime now = OffsetDateTime.now(this.clock);
		List<Long> due;
		try {
			due = this.transaction.execute((status) -> this.releaseRepository.lockDue(now, BATCH)
				.stream()
				.map(AlertRelease::getId)
				.toList());
		}
		catch (RuntimeException ex) {
			log.warn("release scheduler pick failed error={}", ex.getClass().getSimpleName());
			return;
		}
		for (Long releaseId : due) {
			try {
				this.runner.runOnce(releaseId);
			}
			catch (RuntimeException ex) {
				log.warn("release scheduler run failed releaseId={} error={}", releaseId,
						ex.getClass().getSimpleName());
			}
		}
	}

}
