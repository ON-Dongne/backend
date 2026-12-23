package com.ondongne.push;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.push.application.PushPlanner;
import com.ondongne.push.application.PushSender;
import com.ondongne.push.application.RegisterLimiter;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.config.PushWorker;
import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.infra.PushTestKeys;
import com.ondongne.push.infra.VapidSigner;
import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T053: 로그에 남지 않아야 할 것(FR-020)과 전달이 막혀도 발령과 해제가 늦어지지 않는지(SC-006). 전달 서비스와 카카오는 가짜다.
 */
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T053 로그와 지연")
class PushLogAndDelayTest extends PushTestSupport {

	private static final PushTestKeys KEYS = PushTestKeys.create();

	private static final String PHONE_KEY = PushTestKeys.create().publicKey();

	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	private static final int TIMES = 10;

	@DynamicPropertySource
	static void pushKeys(DynamicPropertyRegistry registry) {
		registry.add("ondongne.push.public-key", KEYS::publicKey);
		registry.add("ondongne.push.private-key", KEYS::privateKey);
		registry.add("ondongne.push.subject", () -> "https://ondongne.test");
	}

	@Autowired
	MockMvc mockMvc;

	@MockitoBean
	KakaoGeocoder geocoder;

	@Test
	@DisplayName("켜기, 바꾸기, 보내기, 실패, 해제, 끄기를 해도 로그에 휴대폰 정보와 동네, 글이 없다")
	void logsNothingPersonal(CapturedOutput output) throws Exception {
		given(this.geocoder.findRegion(anyString())).willReturn(Optional.of(new KakaoGeocoder.Region("1199910100",
				"서울 가상구 비밀동", new BigDecimal("37.566500"), new BigDecimal("126.978000"))));
		String admin = login();
		List<String> phones = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			phones.add("https://fcm.googleapis.com/fcm/send/secret-" + UUID.randomUUID());
			register(phones.get(i), 2, 200);
		}
		register(phones.get(0), 3, 200);
		register("https://internal.invalid/secret-" + UUID.randomUUID(), 2, 400);
		this.mockMvc.perform(put("/api/admin/push/demo-device").header("Authorization", "Bearer " + admin)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"endpoint\":\"" + phones.get(0) + "\",\"demoDevice\":true}")).andExpect(status().isOk());
		this.jdbc.update("UPDATE push_devices SET region_set_at = ?", now().minusDays(1));

		this.gateway.answer(phones.get(1), Outcome.REJECTED);
		this.gateway.answer(phones.get(2), Outcome.UNKNOWN);
		this.gateway.answer(phones.get(3), Outcome.GONE);
		long alertId = alert("SAFE182");
		tick();
		this.gateway.whileSending(() -> {
			throw new IllegalStateException(phones.get(1) + " 검정 반소매 비밀동");
		});
		tickAfter(Duration.ofSeconds(5));
		this.gateway.whileSending(() -> {
		});
		visibility(alertId, "HIDDEN_MISSING");
		tickAfter(Duration.ofSeconds(30));
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = ? WHERE alert_id = ?", now(), alertId);
		tickAfter(Duration.ofMinutes(1));
		this.mockMvc
			.perform(post("/api/push/subscription/off").contentType(MediaType.APPLICATION_JSON)
				.content("{\"endpoint\":\"" + phones.get(0) + "\"}"))
			.andExpect(status().isNoContent());

		assertThat(this.gateway.kinds(phones.get(0))).containsExactly("ALERT", "HIDDEN", "RELEASED");
		assertThat(output.getAll()).contains("push alert alertId=" + alertId)
			.contains("push send failed type=IllegalStateException")
			.doesNotContain("secret-", "비밀동", "1199910100", "가상공원", "검정 반소매", "남색 반바지", "가○○알림", PHONE_KEY, AUTH,
					KEYS.privateKey());
	}

	@Test
	@DisplayName("한 단계가 실패해도 나머지를 하고 예외의 글은 남기지 않는다")
	void keepsWorkingAfterFailure(CapturedOutput output) throws Exception {
		PushPlanner broken = mock(PushPlanner.class);
		PushSender watched = mock(PushSender.class);
		willThrow(new IllegalStateException("비밀동")).given(broken).planReleased();
		PushWorker worker = worker(broken, watched);
		worker.start();
		try {
			verify(watched, timeout(5000).atLeast(2)).sendDue();
			verify(broken, atLeastOnce()).planHidden();
			verify(broken, atLeastOnce()).planAlerts();
		}
		finally {
			worker.stop();
		}
		assertThat(output.getAll()).contains("push step failed step=released error=IllegalStateException")
			.doesNotContain("비밀동");
	}

	@Test
	@DisplayName("전달 서비스가 모두 5초씩 답하지 않아도 발령과 해제가 평소처럼 끝난다")
	void slowServiceDoesNotDelayAlerts() throws Exception {
		String admin = login();
		for (int i = 0; i < 200; i++) {
			device("https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID(), 0.1, 5, true);
		}
		measure(admin); // 처음 한 번은 준비 시간이 섞인다
		Times usual = measure(admin);

		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch finished = new CountDownLatch(1);
		this.gateway.whileSending(() -> {
			started.countDown();
			try {
				finished.await(5, TimeUnit.SECONDS);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			throw new IllegalStateException("no answer");
		});
		alert("TEST");
		PushWorker worker = worker(this.planner, this.sender);
		worker.start();
		Times slow;
		try {
			assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
			slow = measure(admin);
			assertThat(finished.getCount()).isEqualTo(1);
		}
		finally {
			finished.countDown();
			worker.stop();
		}

		System.out.printf("SC-006 issue usual=%dms slow=%dms, release usual=%dms slow=%dms%n", usual.issue(),
				slow.issue(), usual.release(), slow.release());
		// 전달 한 번(5초)이라도 기다리면 넘는다. 느린 CI에서도 흔들리지 않게 넉넉히 둔다
		assertThat(slow.issue()).isLessThan(usual.issue() + 1000);
		assertThat(slow.release()).isLessThan(usual.release() + 1000);
	}

	private PushWorker worker(PushPlanner planner, PushSender sender) {
		PushProperties worker = new PushProperties();
		worker.setPublicKey(KEYS.publicKey());
		worker.setPrivateKey(KEYS.privateKey());
		worker.setSubject("https://ondongne.test");
		worker.setPollInterval(Duration.ofMillis(50));
		return new PushWorker(planner, sender, new RegisterLimiter(worker, this.clock),
				new VapidSigner(worker, this.clock), worker);
	}

	/** 발령과 해제를 번갈아 하고 가운데 값을 낸다. */
	private Times measure(String admin) throws Exception {
		List<Long> issue = new ArrayList<>();
		List<Long> release = new ArrayList<>();
		for (int i = 0; i < TIMES; i++) {
			long start = System.nanoTime();
			String response = this.mockMvc
				.perform(multipart("/api/admin/alerts/mock")
					.file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, """
							{ "lastSeenLat": 37.5665, "lastSeenLng": 126.978, "lastSeenAddr": "가상공원 정문",
							  "rawMessage": "[실종경보] 가상 원문. 빨간 후드티.",
							  "missingAt": "2026-01-02T13:30:00+09:00",
							  "missingPerson": { "nameMasked": "가○○", "gender": "M", "age": 70 } }
							""".getBytes(StandardCharsets.UTF_8)))
					.header("Authorization", "Bearer " + admin))
				.andExpect(status().isCreated())
				.andReturn()
				.getResponse()
				.getContentAsString();
			issue.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
			long alertId = JsonMapper.shared().readTree(response).get("alertId").longValue();
			start = System.nanoTime();
			this.mockMvc
				.perform(post("/api/admin/alerts/" + alertId + "/release").header("Authorization", "Bearer " + admin)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"reason\":\"FOUND\"}"))
				.andExpect(status().isOk());
			release.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
		}
		return new Times(median(issue), median(release));
	}

	private static long median(List<Long> values) {
		return values.stream().sorted().toList().get(values.size() / 2);
	}

	private void register(String endpoint, int radiusKm, int expected) throws Exception {
		this.mockMvc.perform(put("/api/push/subscription").contentType(MediaType.APPLICATION_JSON).content("""
				{ "endpoint": "%s", "keys": { "p256dh": "%s", "auth": "%s" },
				  "regionCode": "1199910100", "regionName": "서울 가상구 비밀동", "radiusKm": %d }
				""".formatted(endpoint, PHONE_KEY, AUTH, radiusKm))).andExpect(status().is(expected));
	}

	private String login() throws Exception {
		String response = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return JsonMapper.shared().readTree(response).get("accessToken").asString();
	}

	private record Times(long issue, long release) {
	}

}
