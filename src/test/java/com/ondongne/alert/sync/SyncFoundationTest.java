package com.ondongne.alert.sync;

import java.net.URI;
import java.util.Map;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;
import com.ondongne.alert.domain.SyncCall;
import com.ondongne.alert.domain.SyncCounts;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.domain.UnverifiedReason;
import com.ondongne.alert.sync.infra.SyncHttpClients;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 003 Phase 2 기반 확인: 마이그레이션이 넣은 출처 상태, 호출 기록과 상태 갱신, 결과 분류, 요청 로그의 키 가림, 테스트에서 수집
 * 스케줄러가 꺼져 있는지. 공공 API는 부르지 않는다.
 */
@Transactional
@DisplayName("003 수집 기반")
class SyncFoundationTest extends SyncTestSupport {

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	ApplicationContext context;

	@Test
	@DisplayName("마이그레이션이 두 출처를 미검증·NO_DATA_YET으로 넣는다")
	void migrationSeedsSourceStates() {
		for (AlertSource source : new AlertSource[] { AlertSource.DISASTER_SMS, AlertSource.SAFE182 }) {
			SourceState state = this.sourceStateService.get(source);
			assertThat(state.isVerified()).isFalse();
			assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);
			assertThat(state.getConsecutiveFailures()).isZero();
		}
	}

	@Test
	@DisplayName("키 없음은 KEY_PENDING이고 연속 실패를 세지 않는다")
	void skippedNoKeyMarksKeyPending() {
		SyncCall call = this.recorder.skippedNoKey(AlertSource.SAFE182);

		assertThat(call.getResult()).isEqualTo(SyncResult.SKIPPED_NO_KEY);
		SourceState state = this.sourceStateService.get(AlertSource.SAFE182);
		assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.KEY_PENDING);
		assertThat(state.getConsecutiveFailures()).isZero();
		assertThat(state.getLastSuccessAt()).isNull();
	}

	@Test
	@DisplayName("가짜 출처의 HTTP 오류는 HTTP_ERROR로 남고 연속 실패가 오르며, 정상 호출이 오면 0으로 돌아간다")
	void failureThenSuccessUpdatesState() {
		MockSources sources = mockSources();
		respondStatus(sources.safe182(), HttpStatus.SERVICE_UNAVAILABLE);
		respondFixture(sources.safe182(), "safe182-one.json");

		var started = this.recorder.now();
		try {
			sources.clients().safe182().get().uri("/list?authKey=secret-value").retrieve().body(String.class);
		}
		catch (RuntimeException ex) {
			SyncCall failed = this.recorder.failure(AlertSource.SAFE182, started, ex);
			assertThat(failed.getResult()).isEqualTo(SyncResult.HTTP_ERROR);
			assertThat(failed.getSourceCode()).isEqualTo("503");
		}
		SourceState afterFailure = this.sourceStateService.get(AlertSource.SAFE182);
		assertThat(afterFailure.getConsecutiveFailures()).isEqualTo(1);
		// SOURCE_DOWN은 연속 3회째부터다(T028)
		assertThat(afterFailure.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);

		String body = sources.clients().safe182().get().uri("/list").retrieve().body(String.class);
		assertThat(body).contains("\"list\"");
		SyncCall ok = this.recorder.success(AlertSource.SAFE182, started, "00", new SyncCounts(1, 1, 0, 0, 0, 0, 0));
		assertThat(ok.getResult()).isEqualTo(SyncResult.OK);
		SourceState afterSuccess = this.sourceStateService.get(AlertSource.SAFE182);
		assertThat(afterSuccess.getConsecutiveFailures()).isZero();
		assertThat(afterSuccess.getLastSuccessAt()).isNotNull();
		assertThat(afterSuccess.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);
		sources.verify();
	}

	@Test
	@DisplayName("정상 0건은 OK_EMPTY다")
	void emptySuccessIsOkEmpty() {
		assertThat(this.recorder.success(AlertSource.DISASTER_SMS, this.recorder.now(), "00", SyncCounts.NONE)
			.getResult()).isEqualTo(SyncResult.OK_EMPTY);
	}

	@Test
	@DisplayName("401·403은 KEY_INVALID, 장애는 연속 3회째에 SOURCE_DOWN, 관리자가 남긴 MAPPING_WRONG은 호출 결과로 바뀌지 않는다")
	void reasonRules() {
		assertThat(SourceStateService.nextReason(UnverifiedReason.NO_DATA_YET, SyncResult.HTTP_ERROR, "401", 1))
			.isEqualTo(UnverifiedReason.KEY_INVALID);
		assertThat(SourceStateService.nextReason(UnverifiedReason.NO_DATA_YET, SyncResult.TIMEOUT, null, 2))
			.isEqualTo(UnverifiedReason.NO_DATA_YET);
		assertThat(SourceStateService.nextReason(UnverifiedReason.KEY_PENDING, SyncResult.TIMEOUT, null, 1))
			.isEqualTo(UnverifiedReason.NO_DATA_YET);
		assertThat(SourceStateService.nextReason(UnverifiedReason.KEY_INVALID, SyncResult.TIMEOUT, null, 2))
			.isEqualTo(UnverifiedReason.KEY_INVALID);
		assertThat(SourceStateService.nextReason(UnverifiedReason.NO_DATA_YET, SyncResult.TIMEOUT, null, 3))
			.isEqualTo(UnverifiedReason.SOURCE_DOWN);
		assertThat(SourceStateService.nextReason(UnverifiedReason.NO_DATA_YET, SyncResult.RATE_LIMITED, "22", 5))
			.isEqualTo(UnverifiedReason.NO_DATA_YET);
		assertThat(SourceStateService.nextReason(UnverifiedReason.MAPPING_WRONG, SyncResult.OK, "00", 0))
			.isEqualTo(UnverifiedReason.MAPPING_WRONG);
	}

	@Test
	@DisplayName("요청 로그 주소는 키 파라미터 값을 가린다")
	void maskedUriHidesKeys() {
		String masked = SyncHttpClients
			.masked(URI.create("https://example.invalid/api?serviceKey=abc123&pageNo=1&esntlId=id9&authKey=k7"));

		assertThat(masked).isEqualTo("https://example.invalid/api?serviceKey=***&pageNo=1&esntlId=***&authKey=***");
		assertThat(masked).doesNotContain("abc123", "id9", "k7");
	}

	@Test
	@DisplayName("자동 테스트에서는 수집 스케줄러가 올라오지 않는다")
	void schedulerDisabledInTests() {
		Map<String, SyncScheduler> schedulers = this.context.getBeansOfType(SyncScheduler.class);
		assertThat(schedulers).isEmpty();
	}

}
