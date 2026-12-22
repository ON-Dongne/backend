package com.ondongne.alert.release;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 005 T024 (T-3, FR-006, SC-006): 같은 경보를 다시 해제해도 해제 기록은 한 건이고 단계도 늘지 않는다. 두 요청이 동시에 와도 한
 * 건이다. 값은 모두 가상이다.
 */
class ReleaseIdempotencyTest extends ReleaseTestSupport {

	@Test
	void secondReleaseReturnsSameGroupWithoutNewRecords() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T024-again");
		String admin = login("ADMIN");

		JsonNode first = releaseOk(alertId, "FOUND", admin);
		JsonNode second = releaseOk(alertId, "ERROR_OR_TEST", admin);

		assertThat(first.get("alreadyReleased").asBoolean()).isFalse();
		assertThat(second.get("alreadyReleased").asBoolean()).isTrue();
		assertThat(second.get("releaseGroupId").asLong()).isEqualTo(first.get("releaseGroupId").asLong());
		assertThat(releaseCount(alertId)).isEqualTo(1);
		assertThat(stepCount(alertId)).isEqualTo(4);
		// 두 번째 요청의 근거로 바뀌지 않는다
		assertThat(this.jdbc.queryForObject("SELECT reason FROM alert_releases WHERE alert_id = ?", String.class,
				alertId))
			.isEqualTo("FOUND");
	}

	@Test
	void concurrentReleasesMakeOneRecord() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T024-race");
		String admin = login("ADMIN");
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Future<JsonNode>> calls = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				calls.add(pool.submit(() -> {
					start.await();
					return releaseOk(alertId, "FOUND", admin);
				}));
			}
			start.countDown();
			int fresh = 0;
			for (Future<JsonNode> call : calls) {
				if (!call.get(30, TimeUnit.SECONDS).get("alreadyReleased").asBoolean()) {
					fresh++;
				}
			}
			assertThat(fresh).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(releaseCount(alertId)).isEqualTo(1);
		assertThat(stepCount(alertId)).isEqualTo(4);
	}

	private int releaseCount(long alertId) {
		return this.jdbc.queryForObject("SELECT count(*) FROM alert_releases WHERE alert_id = ?", Integer.class,
				alertId);
	}

	private int stepCount(long alertId) {
		return this.jdbc.queryForObject("""
				SELECT count(*) FROM release_purge_steps s JOIN alert_releases r ON r.release_id = s.release_id
				WHERE r.alert_id = ?
				""", Integer.class, alertId);
	}

}
