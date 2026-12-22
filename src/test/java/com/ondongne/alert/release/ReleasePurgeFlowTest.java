package com.ondongne.alert.release;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.ondongne.alert.domain.PurgeDomain;
import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.domain.ReleaseReason;
import com.ondongne.alert.infra.AlertReleaseRepository;
import com.ondongne.alert.infra.ReleasePurgeStepRepository;
import com.ondongne.alert.release.step.PurgeStepExecutor;
import com.ondongne.alert.release.step.StepResult;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 005 T023 (T-4, FR-011~014, SC-002, SC-005): 한 단계가 실패하면 {@code RETRY_NEEDED}이고 완료로 보이지 않는다. 원인이 없어지면
 * {@code VERIFYING}, 확인 파기 시각이 지나 0건이면 {@code COMPLETED}. 새 Runner(재시작 흉내)가 이어서 끝낸다. 해제 통지가
 * 실패해도 단계 저장과 판정은 그대로다. 값은 모두 가상이다.
 */
class ReleasePurgeFlowTest extends ReleaseTestSupport {

	@Autowired
	AlertReleaseService releaseService;

	@Autowired
	AlertReleaseRepository releaseRepository;

	@Autowired
	ReleasePurgeStepRepository stepRepository;

	@Autowired
	List<PurgeStepExecutor> executors;

	@Autowired
	ReleaseProperties properties;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	@Test
	void failedStepRetriesUntilVerifiedAndCompleted() {
		long alertId = insertPublicAlert("DISASTER_SMS", "T023-flow");
		insertAppearance(alertId);
		long sessionId = insertActiveSearch(alertId);
		AtomicBoolean searchFails = new AtomicBoolean(true);
		AtomicInteger notified = new AtomicInteger();
		AlertRealtimePublisher brokenPublisher = brokenPublisher(notified);

		long groupId = this.releaseService.release(alertId, ReleaseReason.ERROR_OR_TEST, 1L).releaseGroupId();
		long releaseId = groupId;

		// 1. 첫 시도: SEARCH만 실패. 통지가 예외를 던져도 Runner는 끝까지 간다
		runner(searchFails, brokenPublisher).runFirstAttempt(groupId);

		assertThat(notified).hasValue(1);
		Map<String, Object> release = releaseRow(releaseId);
		assertThat(release.get("purge_status")).isEqualTo("RETRY_NEEDED");
		assertThat(release.get("completed_at")).isNull();
		assertThat(stepStatus(releaseId, PurgeDomain.ALERT)).isEqualTo("DONE");
		assertThat(stepStatus(releaseId, PurgeDomain.SEARCH)).isEqualTo("FAILED");
		assertThat(stepStatus(releaseId, PurgeDomain.DENSITY)).isEqualTo("DONE");
		assertThat(stepStatus(releaseId, PurgeDomain.REPORT)).isEqualTo("DONE");
		assertThat(stepError(releaseId, PurgeDomain.SEARCH)).isEqualTo("IllegalStateException");
		assertThat(countPersons(alertId)).isZero();
		assertThat(countTrackPoints(alertId)).isEqualTo(1);
		assertThat(nextAttemptAt(releaseId)).isCloseTo(OffsetDateTime.now(this.clock).plusSeconds(30),
				within(5, ChronoUnit.SECONDS));

		// 2. 같은 원인으로 다시 실패하면 간격이 늘어난다(30초 → 1분)
		OffsetDateTime second = OffsetDateTime.now(this.clock);
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, second))
			.isEqualTo(PurgeStatus.RETRY_NEEDED);
		assertThat(nextAttemptAt(releaseId)).isCloseTo(second.plusMinutes(1), within(1, ChronoUnit.SECONDS));
		assertThat(stepAttempts(releaseId, PurgeDomain.SEARCH)).isEqualTo(2);
		assertThat(stepAttempts(releaseId, PurgeDomain.ALERT)).isEqualTo(1);

		// 3. 원인을 없애고 새 Runner(서버 재시작 흉내)가 이어받는다. 실패했던 단계만 다시 부른다
		searchFails.set(false);
		OffsetDateTime third = OffsetDateTime.now(this.clock);
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, third)).isEqualTo(PurgeStatus.VERIFYING);
		assertThat(stepStatus(releaseId, PurgeDomain.SEARCH)).isEqualTo("DONE");
		assertThat(stepAttempts(releaseId, PurgeDomain.ALERT)).isEqualTo(1);
		assertThat(countTrackPoints(alertId)).isZero();
		assertThat(searchStatus(sessionId)).isEqualTo("PURGED");
		assertThat(releaseRow(releaseId).get("completed_at")).isNull();

		// 4. 확인 파기 시각 전에는 아무것도 하지 않는다
		OffsetDateTime verifyAfter = verifyAfter(releaseId);
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, verifyAfter.minusSeconds(1)))
			.isEqualTo(PurgeStatus.VERIFYING);
		assertThat(stepAttempts(releaseId, PurgeDomain.ALERT)).isEqualTo(1);

		// 5. 확인 파기 사이에 늦게 커밋된 위치 기록이 있으면 지우고 다음 주기에 다시 확인한다
		insertTrackPoint(sessionId, 2);
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, verifyAfter.plusSeconds(1)))
			.isEqualTo(PurgeStatus.VERIFYING);
		assertThat(countTrackPoints(alertId)).isZero();
		assertThat(nextAttemptAt(releaseId)).isCloseTo(verifyAfter.plusSeconds(1).plus(this.properties.getRetryInterval()),
				within(1, ChronoUnit.SECONDS));

		// 6. 확인 파기에서 0건이면 완료
		OffsetDateTime done = verifyAfter.plusMinutes(1);
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, done)).isEqualTo(PurgeStatus.COMPLETED);
		release = releaseRow(releaseId);
		assertThat(release.get("completed_at")).isNotNull();
		assertThat(release.get("next_attempt_at")).isNull();
		// 재시도와 확인 파기에서는 통지를 다시 보내지 않는다
		assertThat(notified).hasValue(1);
		// 완료 뒤에도 실패했던 도메인을 알 수 있게 마지막 실패 이름이 남는다(T048, US4/AC2). 실패한 적 없는 도메인은 비어 있다
		assertThat(stepStatus(releaseId, PurgeDomain.SEARCH)).isEqualTo("DONE");
		assertThat(stepError(releaseId, PurgeDomain.SEARCH)).isEqualTo("IllegalStateException");
		assertThat(stepError(releaseId, PurgeDomain.ALERT)).isNull();
		assertThat(stepError(releaseId, PurgeDomain.DENSITY)).isNull();
		assertThat(stepError(releaseId, PurgeDomain.REPORT)).isNull();

		// 7. 완료된 해제는 다시 돌려도 그대로다
		assertThat(runner(searchFails, brokenPublisher).runOnce(releaseId, done.plusMinutes(1)))
			.isEqualTo(PurgeStatus.COMPLETED);
	}

	@Test
	void backoffGrowsToMaximum() {
		ReleasePurgeRunner runner = runner(new AtomicBoolean(false), brokenPublisher(new AtomicInteger()));

		assertThat(runner.backoff(1)).isEqualTo(Duration.ofSeconds(30));
		assertThat(runner.backoff(2)).isEqualTo(Duration.ofMinutes(1));
		assertThat(runner.backoff(3)).isEqualTo(Duration.ofMinutes(2));
		assertThat(runner.backoff(4)).isEqualTo(Duration.ofMinutes(5));
		assertThat(runner.backoff(9)).isEqualTo(Duration.ofMinutes(5));
	}

	/** SEARCH 실행기만 스위치로 실패하게 감싼 Runner. 나머지는 실제 실행기다. */
	private ReleasePurgeRunner runner(AtomicBoolean searchFails, AlertRealtimePublisher publisher) {
		List<PurgeStepExecutor> wrapped = new ArrayList<>();
		for (PurgeStepExecutor executor : this.executors) {
			if (executor.domain() != PurgeDomain.SEARCH) {
				wrapped.add(executor);
				continue;
			}
			wrapped.add(new PurgeStepExecutor() {
				@Override
				public PurgeDomain domain() {
					return PurgeDomain.SEARCH;
				}

				@Override
				public StepResult purge(long alertId) {
					if (searchFails.get()) {
						throw new IllegalStateException("가상 실패");
					}
					return executor.purge(alertId);
				}
			});
		}
		return new ReleasePurgeRunner(this.releaseRepository, this.stepRepository, wrapped, publisher,
				this.properties, this.transactionManager, this.clock);
	}

	private static AlertRealtimePublisher brokenPublisher(AtomicInteger calls) {
		return new AlertRealtimePublisher() {
			@Override
			public void publishAlertReleased(long alertId, OffsetDateTime releasedAt) {
				calls.incrementAndGet();
				throw new IllegalStateException("가상 통지 실패");
			}

			// 다른 통지는 이 테스트에서 쓰지 않는다
			@Override
			public void publishDensityUpdated(long alertId) {
			}

			@Override
			public void publishReportUpdated(long alertId, long reportId, String action, String status,
					long unhandledReports) {
			}

			@Override
			public void publishKpiUpdated(Long alertId, long activeSearchers, long unhandledReports) {
			}
		};
	}

	private Map<String, Object> releaseRow(long releaseId) {
		return this.jdbc.queryForMap("SELECT purge_status, completed_at, next_attempt_at FROM alert_releases "
				+ "WHERE release_id = ?", releaseId);
	}

	private OffsetDateTime nextAttemptAt(long releaseId) {
		return this.jdbc.queryForObject("SELECT next_attempt_at FROM alert_releases WHERE release_id = ?",
				OffsetDateTime.class, releaseId);
	}

	private OffsetDateTime verifyAfter(long releaseId) {
		return this.jdbc.queryForObject("SELECT verify_after FROM alert_releases WHERE release_id = ?",
				OffsetDateTime.class, releaseId);
	}

	private String stepStatus(long releaseId, PurgeDomain domain) {
		return stepColumn("status", releaseId, domain, String.class);
	}

	private String stepError(long releaseId, PurgeDomain domain) {
		return stepColumn("last_error", releaseId, domain, String.class);
	}

	private int stepAttempts(long releaseId, PurgeDomain domain) {
		return stepColumn("attempts", releaseId, domain, Integer.class);
	}

	private <T> T stepColumn(String column, long releaseId, PurgeDomain domain, Class<T> type) {
		return this.jdbc.queryForObject("SELECT " + column + " FROM release_purge_steps WHERE release_id = ? "
				+ "AND domain = ?", type, releaseId, domain.name());
	}

	private String searchStatus(long sessionId) {
		return this.jdbc.queryForObject("SELECT status FROM search_sessions WHERE session_id = ?", String.class,
				sessionId);
	}

}
