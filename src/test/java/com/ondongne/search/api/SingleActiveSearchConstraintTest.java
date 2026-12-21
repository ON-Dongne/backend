package com.ondongne.search.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-2: 1인 동시 1수색 불변식(같은 경보 복구 200, 다른 경보 시작 거부 409 ALREADY_SEARCHING)을 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-2 1인 1수색 불변식 및 동일 경보 복구")
class SingleActiveSearchConstraintTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	private long primaryAlertId;

	private Long secondAlertId;

	private Long releasedAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		this.primaryAlertId = active.get(0).getId();

		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert second = Alert.issueTest(false, "서울특별시 강남구 대치동", "대치역 3번 출구", new BigDecimal("37.494500"),
				new BigDecimal("127.063200"), "[실종경보] 대치역 3번 출구 테스트 경보", now, null);
		this.secondAlertId = this.alertRepository.saveAndFlush(second).getId();

		Alert released = Alert.issueTest(false, "서울특별시 서초구 서초동", "강남역 9번 출구", new BigDecimal("37.497900"),
				new BigDecimal("127.027600"), "[실종경보] 이미 해제된 테스트 경보", now.minusHours(3), null);
		released.release(now.minusHours(1));
		this.releasedAlertId = this.alertRepository.saveAndFlush(released).getId();
	}

	@AfterEach
	void tearDown() {
		this.searchSessionRepository.deleteAll();
		if (this.secondAlertId != null) {
			this.alertRepository.deleteById(this.secondAlertId);
		}
		if (this.releasedAlertId != null) {
			this.alertRepository.deleteById(this.releasedAlertId);
		}
	}

	@Test
	@DisplayName("같은 경보 재요청 시 200 resumed=true로 복구하고, 다른 경보 시작은 409 ALREADY_SEARCHING으로 차단한다")
	void resumesSameAlertAndBlocksSecondActiveAlert() throws Exception {
		JsonNode auth = demoCitizen(1);
		String token = auth.get("accessToken").asText();
		long userId = auth.get("user").get("userId").asLong();

		MvcResult first = this.mockMvc
			.perform(post("/api/alerts/" + this.primaryAlertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.alertId").value(this.primaryAlertId))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.resumed").value(false))
			.andReturn();
		long sessionId = this.jsonMapper.readTree(first.getResponse().getContentAsString()).get("sessionId").asLong();

		this.mockMvc
			.perform(post("/api/alerts/" + this.primaryAlertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionId").value(sessionId))
			.andExpect(jsonPath("$.resumed").value(true));

		this.mockMvc
			.perform(post("/api/alerts/" + this.secondAlertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALREADY_SEARCHING"));

		assertThat(this.searchSessionRepository.findByUserIdAndStatus(userId, SearchSessionStatus.ACTIVE))
			.get()
			.extracting((s) -> s.getAlertId())
			.isEqualTo(this.primaryAlertId);

		this.mockMvc.perform(get("/api/searches/active").header("Authorization", "Bearer " + token))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionId").value(sessionId))
			.andExpect(jsonPath("$.alertId").value(this.primaryAlertId));

		this.mockMvc
			.perform(
					post("/api/alerts/" + this.releasedAlertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));
	}

	@Test
	@DisplayName("같은 사람이 동시에 두 번 눌러도 ACTIVE 세션은 하나다: 같은 경보는 201·200, 다른 경보는 201·409")
	void concurrentStartsKeepSingleActiveSession() throws Exception {
		JsonNode auth = demoCitizen(1);
		String token = auth.get("accessToken").asText();
		long userId = auth.get("user").get("userId").asLong();

		// 경합이 실제로 겹치도록 여러 번 반복한다
		for (int round = 0; round < 5; round++) {
			this.searchSessionRepository.deleteAll();
			assertThat(startConcurrently(token, this.primaryAlertId, this.primaryAlertId)).containsExactly(200, 201);
			assertThat(activeSessionCount(userId)).isEqualTo(1);

			this.searchSessionRepository.deleteAll();
			assertThat(startConcurrently(token, this.primaryAlertId, this.secondAlertId)).containsExactly(201, 409);
			assertThat(activeSessionCount(userId)).isEqualTo(1);
		}
	}

	/** 두 시작 요청을 같은 순간에 보내고 응답 상태를 오름차순으로 돌려준다. */
	private List<Integer> startConcurrently(String token, long alertA, long alertB) throws Exception {
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Future<Integer>> futures = new ArrayList<>();
			for (long alertId : new long[] { alertA, alertB }) {
				Callable<Integer> call = () -> {
					ready.countDown();
					go.await(5, TimeUnit.SECONDS);
					return this.mockMvc
						.perform(post("/api/alerts/" + alertId + "/searches").header("Authorization", "Bearer " + token))
						.andReturn()
						.getResponse()
						.getStatus();
				};
				futures.add(pool.submit(call));
			}
			ready.await(5, TimeUnit.SECONDS);
			go.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> future : futures) {
				statuses.add(future.get(10, TimeUnit.SECONDS));
			}
			statuses.sort(Integer::compare);
			return statuses;
		}
		finally {
			pool.shutdownNow();
		}
	}

	private long activeSessionCount(long userId) {
		return this.searchSessionRepository.findAll()
			.stream()
			.filter((s) -> s.getUserId().equals(userId) && s.getStatus() == SearchSessionStatus.ACTIVE)
			.count();
	}

	private JsonNode demoCitizen(int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString());
	}

}
