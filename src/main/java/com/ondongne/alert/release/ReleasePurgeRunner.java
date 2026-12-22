package com.ondongne.alert.release;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.PurgeDomain;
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
 * 005 파기 실행 (research 2, 3). 해제 확정 커밋 뒤에 부른다. 해제마다 아직 끝나지 않은 단계를 ALERT, SEARCH, DENSITY, REPORT 순으로
 * 등록된 실행기에 맡기고, 단계마다 따로 커밋해 결과를 남긴다. 한 단계가 실패해도 나머지를 계속 부른다.
 *
 * <p>첫 시도가 끝나면 성공 여부와 상관없이 경보마다 해제 통지를 한 번 보낸다. 통지 실패는 잡아 {@code alertId}와 예외 이름만 남긴다
 * (FR-014, FR-019). 해제 상태 전이, 재시도 간격, 확인 파기는 US2(T030)에서 더한다.
 */
@Component
public class ReleasePurgeRunner {

	private static final Logger log = LoggerFactory.getLogger(ReleasePurgeRunner.class);

	private final AlertReleaseRepository releaseRepository;

	private final ReleasePurgeStepRepository stepRepository;

	private final Map<PurgeDomain, PurgeStepExecutor> executors;

	private final AlertRealtimePublisher publisher;

	private final TransactionTemplate requiresNew;

	private final Clock clock;

	public ReleasePurgeRunner(AlertReleaseRepository releaseRepository, ReleasePurgeStepRepository stepRepository,
			List<PurgeStepExecutor> executors, AlertRealtimePublisher publisher,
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
			runSteps(release);
		}
		for (AlertRelease release : releases) {
			notifyReleased(release);
		}
	}

	private void runSteps(AlertRelease release) {
		List<ReleasePurgeStep> steps = this.stepRepository.findByReleaseId(release.getId())
			.stream()
			.filter(ReleasePurgeStep::needsRun)
			.sorted(Comparator.comparing(ReleasePurgeStep::getDomain))
			.toList();
		for (ReleasePurgeStep step : steps) {
			PurgeStepExecutor executor = this.executors.get(step.getDomain());
			if (executor == null) {
				continue;
			}
			try {
				StepResult result = executor.purge(release.getAlertId());
				record(step, (s) -> s.succeed(result.deletedCount(), result.detail(), now()));
			}
			catch (RuntimeException ex) {
				log.warn("release purge step failed releaseId={} domain={} error={}", release.getId(),
						step.getDomain(), ex.getClass().getSimpleName());
				record(step, (s) -> s.fail(ex, now()));
			}
		}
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

	private OffsetDateTime now() {
		return OffsetDateTime.now(this.clock);
	}

}
