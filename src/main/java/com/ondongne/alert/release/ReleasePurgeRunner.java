package com.ondongne.alert.release;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.domain.ReleasePurgeStep;
import com.ondongne.alert.infra.AlertReleaseRepository;
import com.ondongne.alert.infra.ReleasePurgeStepRepository;
import com.ondongne.alert.release.step.PurgeStepExecutor;
import com.ondongne.alert.release.step.StepResult;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 005 파기 실행 (research 2, 3, data-model.md 3장). 해제 한 건을 {@code FOR UPDATE SKIP LOCKED}로 잡고 상태에 따라 한 번 진행한다.
 * <ul>
 * <li>{@code IN_PROGRESS}, {@code RETRY_NEEDED}: 아직 성공하지 못한 단계를 ALERT, SEARCH, DENSITY, REPORT 순으로 부른다. 모두
 * {@code DONE}이면 {@code VERIFYING}, 하나라도 실패하면 {@code RETRY_NEEDED}(다음 시도 30초, 1분, 2분, 이후 상한).</li>
 * <li>{@code VERIFYING}: 확인 파기 시각이 지났으면 네 단계를 모두 다시 부른다. 지운 건수 합이 0이면 {@code COMPLETED}, 0보다 크면
 * 늦게 커밋된 기록을 지운 것이므로 다음 주기에 다시 확인한다. 실패하면 {@code RETRY_NEEDED}.</li>
 * </ul>
 * 단계 결과는 단계마다 따로 커밋한다. 한 단계가 실패해도 나머지를 계속 부른다. 잠금은 해제 행에만 걸고 도메인 파기는 각자 커밋한다.
 *
 * <p>해제 통지는 첫 시도가 끝난 뒤 성공 여부와 상관없이 경보마다 한 번 보낸다. 재시도와 확인 파기에서는 다시 보내지 않는다. 통지
 * 실패는 잡아 {@code alertId}와 예외 이름만 남긴다(FR-014, FR-019).
 */
@Component
public class ReleasePurgeRunner {

	private static final Logger log = LoggerFactory.getLogger(ReleasePurgeRunner.class);

	/** 재시도 간격을 두 배씩 늘리는 횟수. 이 횟수를 넘으면 상한을 쓴다(30초, 1분, 2분, 상한). */
	private static final int DOUBLING_STEPS = 3;

	private final AlertReleaseRepository releaseRepository;

	private final ReleasePurgeStepRepository stepRepository;

	private final Map<PurgeDomain, PurgeStepExecutor> executors;

	private final AlertRealtimePublisher publisher;

	private final ReleaseProperties properties;

	private final TransactionTemplate requiresNew;

	private final Clock clock;

	public ReleasePurgeRunner(AlertReleaseRepository releaseRepository, ReleasePurgeStepRepository stepRepository,
			List<PurgeStepExecutor> executors, AlertRealtimePublisher publisher, ReleaseProperties properties,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.releaseRepository = releaseRepository;
		this.stepRepository = stepRepository;
		this.executors = new EnumMap<>(PurgeDomain.class);
		for (PurgeStepExecutor executor : executors) {
			if (this.executors.putIfAbsent(executor.domain(), executor) != null) {
				throw new IllegalStateException("파기 단계 실행기가 겹친다: " + executor.domain());
			}
		}
		this.publisher = publisher;
		this.properties = properties;
		this.requiresNew = new TransactionTemplate(transactionManager);
		this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/**
	 * 묶음의 첫 파기 시도와 해제 통지. 해제 확정 트랜잭션이 커밋된 뒤, 트랜잭션 밖에서 부른다.
	 */
	public void runFirstAttempt(long releaseGroupId) {
		List<AlertRelease> releases = this.releaseRepository.findByReleaseGroupIdOrderByIdAsc(releaseGroupId);
		for (AlertRelease release : releases) {
			runOnce(release.getId());
		}
		for (AlertRelease release : releases) {
			notifyReleased(release);
		}
	}

	/**
	 * 해제 한 건을 지금 시각으로 한 번 진행한다. 스케줄러와 관리자 다시 시도가 부른다.
	 * @return 진행 뒤 상태. 다른 곳이 잡고 있어 건너뛰었으면 {@code null}
	 */
	public PurgeStatus runOnce(long releaseId) {
		return runOnce(releaseId, OffsetDateTime.now(this.clock));
	}

	/**
	 * {@link #runOnce(long)}와 같되 기준 시각을 받는다. 테스트가 확인 파기 시각을 넘겨 부를 때 쓴다.
	 */
	public PurgeStatus runOnce(long releaseId, OffsetDateTime now) {
		return this.requiresNew.execute((status) -> {
			AlertRelease release = this.releaseRepository.lockByIdSkipLocked(releaseId).orElse(null);
			if (release == null) {
				return null;
			}
			switch (release.getPurgeStatus()) {
				case IN_PROGRESS, RETRY_NEEDED -> runPending(release, now);
				case VERIFYING -> verify(release, now);
				case COMPLETED -> {
					// 더 바뀌지 않는다
				}
			}
			this.releaseRepository.save(release);
			return release.getPurgeStatus();
		});
	}

	private void runPending(AlertRelease release, OffsetDateTime now) {
		List<ReleasePurgeStep> steps = steps(release).stream().filter(ReleasePurgeStep::needsRun).toList();
		Attempt attempt = runSteps(release, steps, now);
		if (attempt.failedSteps() > 0) {
			release.markRetryNeeded(now.plus(backoff(attempt.maxFailedAttempts())));
		}
		else {
			release.markStepsDone();
		}
	}

	private void verify(AlertRelease release, OffsetDateTime now) {
		if (!release.canVerify(now)) {
			return;
		}
		Attempt attempt = runSteps(release, steps(release), now);
		if (attempt.failedSteps() > 0) {
			release.markRetryNeeded(now.plus(backoff(attempt.maxFailedAttempts())));
		}
		else if (attempt.deleted() == 0) {
			release.complete(now);
		}
		else {
			// 해제 직전에 활성 확인을 통과한 쓰기가 첫 파기 뒤에 커밋됐다. 다음 주기에 다시 확인한다
			log.info("release verify purged late writes releaseId={} deleted={}", release.getId(), attempt.deleted());
			release.keepVerifying(now.plus(this.properties.getRetryInterval()));
		}
	}

	private List<ReleasePurgeStep> steps(AlertRelease release) {
		return this.stepRepository.findByReleaseId(release.getId())
			.stream()
			.sorted(Comparator.comparing(ReleasePurgeStep::getDomain))
			.toList();
	}

	/**
	 * 단계를 차례로 부르고 결과를 단계마다 따로 커밋한다. 넘겨받은 단계 객체는 이 트랜잭션이 읽은 값이라 갱신 전 시도 횟수를 갖는다.
	 */
	private Attempt runSteps(AlertRelease release, List<ReleasePurgeStep> steps, OffsetDateTime now) {
		long deleted = 0;
		int failed = 0;
		int maxFailedAttempts = 0;
		for (ReleasePurgeStep step : steps) {
			PurgeStepExecutor executor = this.executors.get(step.getDomain());
			try {
				if (executor == null) {
					throw new IllegalStateException("파기 단계 실행기가 없다");
				}
				StepResult result = executor.purge(release.getAlertId());
				record(step, (s) -> s.succeed(result.deletedCount(), result.detail(), now));
				deleted += result.deletedCount();
			}
			catch (RuntimeException ex) {
				failed++;
				maxFailedAttempts = Math.max(maxFailedAttempts, step.getAttempts() + 1);
				log.warn("release purge step failed releaseId={} domain={} error={}", release.getId(),
						step.getDomain(), ex.getClass().getSimpleName());
				record(step, (s) -> s.fail(ex, now));
			}
		}
		return new Attempt(deleted, failed, maxFailedAttempts);
	}

	/**
	 * 실패한 단계의 시도 횟수로 다음 간격을 정한다. 첫 실패 30초, 두 번째 1분, 세 번째 2분, 그 뒤로는 상한(5분).
	 */
	Duration backoff(int failures) {
		Duration base = this.properties.getRetryInterval();
		Duration max = this.properties.getMaxBackoff();
		if (failures > DOUBLING_STEPS) {
			return max;
		}
		Duration next = base.multipliedBy(1L << Math.max(0, failures - 1));
		return (next.compareTo(max) > 0) ? max : next;
	}

	private void record(ReleasePurgeStep step, Consumer<ReleasePurgeStep> change) {
		this.requiresNew.executeWithoutResult((status) -> {
			ReleasePurgeStep current = this.stepRepository
				.findById(new ReleasePurgeStep.StepId(step.getReleaseId(), step.getDomain()))
				.orElseThrow(() -> new IllegalStateException("파기 단계가 없다"));
			change.accept(current);
		});
	}

	private void notifyReleased(AlertRelease release) {
		try {
			this.publisher.publishAlertReleased(release.getAlertId(), release.getReleasedAt());
		}
		catch (RuntimeException ex) {
			log.warn("release notify failed alertId={} error={}", release.getAlertId(), ex.getClass().getSimpleName());
		}
	}

	/** 한 번 진행한 결과. 실패한 단계가 있으면 건수는 판정에 쓰지 않는다. */
	private record Attempt(long deleted, int failedSteps, int maxFailedAttempts) {
	}

}
