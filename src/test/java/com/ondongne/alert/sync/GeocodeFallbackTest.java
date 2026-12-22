package com.ondongne.alert.sync;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.application.LastSeenPlaceFilledEvent;
import com.ondongne.alert.application.AlertQueryService.Location;
import com.ondongne.alert.api.dto.AlertSummaryResponse;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.domain.ExtractedAppearance;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.alert.infra.MissingPersonRepository;
import com.ondongne.alert.sync.infra.DisasterSmsClient.DisasterSmsMessage;
import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.alert.sync.infra.PhotoFetcher;
import com.ondongne.alert.sync.infra.Safe182Client;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * T051 (US5): 목격 장소를 카카오 주소 검색으로 좌표로 바꾸고, 못 찾으면 발송 지역 좌표({@code REGION}), 둘 다 없으면
 * {@code NONE}으로 둔다(FR-013~015). {@code NONE} 경보는 반경 조회에서 빠지고, 다음 수집에서 다시 찾는다. 카카오는 부르지 않고
 * 가짜 서버가 답한다. 장소·좌표는 모두 가상이다.
 */
@DisplayName("T051 목격 장소 좌표 변환과 대략 위치")
class GeocodeFallbackTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private static final String PLACE = "서울특별시 가상구 가상동 1";

	private static final String REGION = "서울특별시 가상구";

	private static final String FOUND = """
			{"meta":{"total_count":1,"pageable_count":1,"is_end":true},
			 "documents":[{"address_name":"서울특별시 가상구 가상동 1","address_type":"REGION_ADDR",
			   "x":"126.978123456","y":"37.566654321"}]}
			""";

	private static final String FOUND_REGION = """
			{"meta":{"total_count":1,"pageable_count":1,"is_end":true},
			 "documents":[{"address_name":"서울특별시 가상구","address_type":"REGION","x":"127.0","y":"37.5"}]}
			""";

	private static final String EMPTY = """
			{"meta":{"total_count":0,"pageable_count":0,"is_end":true},"documents":[]}
			""";

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	MissingPersonRepository missingPersonRepository;

	@Autowired
	AppearanceRepository appearanceRepository;

	@Autowired
	PhotoFetcher photoFetcher;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	IncidentLinker incidentLinker;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	MissTracker missTracker;

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	AlertQueryService alertQueryService;

	@Autowired
	FakeAppearanceExtractor extractor;

	@MockitoSpyBean
	PlaceGeocodeRefiner refiner;

	private AlertCleanup cleanup;

	private long lastCallId;

	private Clock clock;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL "
				+ "WHERE source = 'SAFE182'");
	}

	@AfterEach
	void restore() {
		this.extractor.reset();
		this.jdbc.update("DELETE FROM appearances WHERE person_id IN (SELECT person_id FROM missing_persons p "
				+ "JOIN alerts a USING (alert_id) WHERE a.source <> 'TEST')");
		this.cleanup.restore();
		this.jdbc.update("DELETE FROM sync_calls WHERE call_id > ?", this.lastCallId);
		this.jdbc.update("""
				UPDATE source_states SET verified = FALSE, verified_at = NULL, verified_by = NULL,
				       unverified_reason = 'NO_DATA_YET', last_call_at = NULL, last_result = NULL,
				       last_success_at = NULL, consecutive_failures = 0
				""");
	}

	@Test
	@DisplayName("장소를 찾으면 EXACT이고 소수 6자리 좌표, 요청은 KakaoAK 헤더로 장소를 묻는다")
	void placeFoundIsExact() {
		MockSources sources = mockSources();
		sources.kakaoLocal()
			.expect(requestTo(org.hamcrest.Matchers.startsWith(KAKAO_LOCAL_BASE + KakaoGeocoder.PATH)))
			.andExpect(method(HttpMethod.GET))
			.andExpect(header(HttpHeaders.AUTHORIZATION, "KakaoAK test-kakao-key"))
			.andExpect(queryParam("query", org.hamcrest.Matchers.anything()))
			.andRespond(withSuccess(FOUND, MediaType.APPLICATION_JSON));

		Alert.Coordinates found = geocoder(sources, "test-kakao-key").locate(PLACE, REGION);

		assertThat(found.precision()).isEqualTo(CoordPrecision.EXACT);
		assertThat(found.lat()).isEqualByComparingTo("37.566654");
		assertThat(found.lng()).isEqualByComparingTo("126.978123");
		sources.verify();
	}

	@Test
	@DisplayName("장소를 못 찾으면 발송 지역으로 다시 찾아 REGION, 둘 다 없으면 NONE")
	void regionFallbackThenNone() {
		MockSources sources = mockSources();
		respondJson(sources.kakaoLocal(), EMPTY);
		respondJson(sources.kakaoLocal(), FOUND_REGION);
		respondJson(sources.kakaoLocal(), EMPTY);
		respondJson(sources.kakaoLocal(), EMPTY);
		KakaoGeocoder geocoder = geocoder(sources, "test-kakao-key");

		Alert.Coordinates region = geocoder.locate(PLACE, REGION);
		Alert.Coordinates none = geocoder.locate(PLACE, REGION);

		assertThat(region.precision()).isEqualTo(CoordPrecision.REGION);
		assertThat(region.lat()).isEqualByComparingTo("37.5");
		assertThat(region.lng()).isEqualByComparingTo("127.0");
		assertThat(none).isEqualTo(Alert.Coordinates.none());
		sources.verify();
	}

	@Test
	@DisplayName("장소가 없으면 발송 지역만 찾고, 여러 지역이면 첫 지역에서 '전체'를 떼고 찾는다")
	void regionOnlyUsesFirstRegion() {
		MockSources sources = mockSources();
		sources.kakaoLocal()
			.expect(queryParam("query", URLEncoder.encode("서울특별시", StandardCharsets.UTF_8)))
			.andRespond(withSuccess(FOUND_REGION, MediaType.APPLICATION_JSON));

		Alert.Coordinates region = geocoder(sources, "test-kakao-key").locate(null, "서울특별시 전체,경기도 가상시");

		assertThat(region.precision()).isEqualTo(CoordPrecision.REGION);
		sources.verify();
	}

	@Test
	@DisplayName("호출이 실패하면 지역으로 넘어가지 않고 NONE, 키가 없으면 부르지 않고 NONE")
	void failureAndNoKeyAreNone() {
		MockSources failing = mockSources();
		failing.kakaoLocal().expect(anything()).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		MockSources noKey = mockSources();
		noKey.kakaoLocal().expect(never(), anything());

		assertThat(geocoder(failing, "test-kakao-key").locate(PLACE, REGION)).isEqualTo(Alert.Coordinates.none());
		assertThat(geocoder(noKey, "").locate(PLACE, REGION)).isEqualTo(Alert.Coordinates.none());
		failing.verify();
		noKey.verify();
	}

	@Test
	@DisplayName("수집 때 좌표를 못 찾은 NONE 경보는 반경 조회에서 빠지고, 다음 수집에서 찾으면 좌표가 채워져 반경에 든다")
	void noneAlertIsRetriedOnNextCollect() {
		LocalDate today = LocalDate.now(this.clock);
		String row = safe182Json(List.of(new Safe182Row("9300001", today, "가나다", true, 79, PLACE)));
		MockSources sources = mockSources();
		respondJson(sources.safe182(), row);
		respondStatus(sources.kakaoLocal(), HttpStatus.SERVICE_UNAVAILABLE);
		respondJson(sources.safe182(), row);
		respondJson(sources.kakaoLocal(), FOUND);
		respondJson(sources.safe182(), row);
		Safe182Collector collector = collector(sources);

		collector.collect();
		long alertId = alertId("9300001");
		assertThat(precision(alertId)).isEqualTo("NONE");
		assertThat(nearbyIds()).doesNotContain(alertId);

		collector.collect();
		Map<String, Object> located = this.jdbc
			.queryForMap("SELECT coord_precision, last_seen_lat, last_seen_lng FROM alerts WHERE alert_id = ?", alertId);
		assertThat(located.get("coord_precision")).isEqualTo("EXACT");
		assertThat((BigDecimal) located.get("last_seen_lat")).isEqualByComparingTo("37.566654");
		assertThat(nearbyIds()).contains(alertId);

		// 좌표가 생긴 뒤에는 다시 찾지 않는다(세 번째 수집에 카카오 응답이 없다)
		collector.collect();
		assertThat(precision(alertId)).isEqualTo("EXACT");
		sources.verify();
	}

	@Test
	@DisplayName("문자 경보가 발송 지역으로 REGION이 된 뒤 착의 추출이 장소를 채우면, 그 장소로 다시 찾으라고 한 번 알린다")
	void smsPlaceFilledTriggersRefine() {
		this.extractor.behave((raw) -> Optional.of(new ExtractedAppearance(null, null, "회색 점퍼", null, null, null,
				PLACE, null, null, null)));
		MockSources sources = mockSources();
		respondJson(sources.kakaoLocal(), FOUND_REGION);

		upserter(sources).upsertDisasterSms(sms("930001"), true);
		long alertId = smsAlertId("930001");
		assertThat(precision(alertId)).isEqualTo("REGION");

		verify(this.refiner, timeout(5000)).onPlaceFilled(new LastSeenPlaceFilledEvent(alertId, PLACE));
		awaitExtraction(alertId);
		sources.verify();
	}

	@Test
	@DisplayName("장소로 찾으면 REGION을 EXACT로 바꾸고, 못 찾으면 REGION을 그대로 둔다. 지역으로는 다시 찾지 않는다")
	void refineRegionWithPlace() {
		MockSources sources = mockSources();
		respondJson(sources.kakaoLocal(), FOUND_REGION);
		respondJson(sources.kakaoLocal(), FOUND_REGION);
		CollectedAlertUpserter upserter = upserter(sources);
		upserter.upsertDisasterSms(sms("930002"), true);
		upserter.upsertDisasterSms(sms("930003"), true);
		long found = smsAlertId("930002");
		long notFound = smsAlertId("930003");
		awaitExtraction(found);
		awaitExtraction(notFound);
		sources.verify();

		MockSources refine = mockSources();
		respondJson(refine.kakaoLocal(), FOUND);
		respondJson(refine.kakaoLocal(), EMPTY);
		PlaceGeocodeRefiner refiner = refiner(refine);

		refiner.onPlaceFilled(new LastSeenPlaceFilledEvent(found, PLACE));
		refiner.onPlaceFilled(new LastSeenPlaceFilledEvent(notFound, PLACE));

		Map<String, Object> exact = this.jdbc
			.queryForMap("SELECT coord_precision, last_seen_lat, last_seen_lng FROM alerts WHERE alert_id = ?", found);
		assertThat(exact.get("coord_precision")).isEqualTo("EXACT");
		assertThat((BigDecimal) exact.get("last_seen_lat")).isEqualByComparingTo("37.566654");
		assertThat((BigDecimal) exact.get("last_seen_lng")).isEqualByComparingTo("126.978123");
		Map<String, Object> kept = this.jdbc
			.queryForMap("SELECT coord_precision, last_seen_lat FROM alerts WHERE alert_id = ?", notFound);
		assertThat(kept.get("coord_precision")).isEqualTo("REGION");
		assertThat((BigDecimal) kept.get("last_seen_lat")).isEqualByComparingTo("37.5");
		// 두 번째 경보도 장소 검색 한 번뿐이다(지역 검색 응답을 두지 않았다)
		refine.verify();
	}

	@Test
	@DisplayName("그 사이 해제된 경보는 장소로 찾아도 바꾸지 않는다")
	void refineSkipsReleased() {
		MockSources sources = mockSources();
		respondJson(sources.kakaoLocal(), FOUND_REGION);
		upserter(sources).upsertDisasterSms(sms("930004"), true);
		long released = smsAlertId("930004");
		awaitExtraction(released);
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE alert_id = ?", released);

		MockSources refine = mockSources();
		respondJson(refine.kakaoLocal(), FOUND);
		refiner(refine).onPlaceFilled(new LastSeenPlaceFilledEvent(released, PLACE));

		Map<String, Object> row = this.jdbc
			.queryForMap("SELECT coord_precision, last_seen_lat FROM alerts WHERE alert_id = ?", released);
		assertThat(row.get("coord_precision")).isEqualTo("REGION");
		assertThat((BigDecimal) row.get("last_seen_lat")).isEqualByComparingTo("37.5");
		refine.verify();
	}

	private DisasterSmsMessage sms(String sn) {
		return new DisasterSmsMessage(sn, "[가상경찰서] " + PLACE + " 부근에서 배회 중인 79세 남성을 찾습니다. 회색 점퍼.", REGION,
				OffsetDateTime.now(this.clock));
	}

	private long smsAlertId(String msgSn) {
		return this.jdbc.queryForObject("SELECT alert_id FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = ?",
				Long.class, msgSn);
	}

	private void awaitExtraction(long alertId) {
		await().atMost(Duration.ofSeconds(5))
			.until(() -> !"PENDING".equals(this.jdbc.queryForObject("""
					SELECT ap.extract_status FROM appearances ap JOIN missing_persons p USING (person_id)
					WHERE p.alert_id = ?""", String.class, alertId)));
	}

	private CollectedAlertUpserter upserter(MockSources sources) {
		return new CollectedAlertUpserter(this.alertRepository, this.missingPersonRepository,
				this.appearanceRepository, this.photoFetcher, this.events, this.incidentLinker,
				geocoder(sources, "test-kakao-key"), this.transactionManager, this.clock);
	}

	private PlaceGeocodeRefiner refiner(MockSources sources) {
		return new PlaceGeocodeRefiner(geocoder(sources, "test-kakao-key"), this.alertRepository,
				this.transactionManager);
	}

	private KakaoGeocoder geocoder(MockSources sources, String key) {
		SyncProperties properties = keyedProperties();
		properties.getKakaoLocal().setRestApiKey(key);
		return new KakaoGeocoder(sources.clients(), properties, this.jsonMapper);
	}

	private Safe182Collector collector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		properties.getKakaoLocal().setRestApiKey("test-kakao-key");
		CollectedAlertUpserter upserter = new CollectedAlertUpserter(this.alertRepository,
				this.missingPersonRepository, this.appearanceRepository, this.photoFetcher, this.events,
				this.incidentLinker, new KakaoGeocoder(sources.clients(), properties, this.jsonMapper),
				this.transactionManager, this.clock);
		return new Safe182Collector(new Safe182Client(sources.clients(), properties, this.jsonMapper, this.clock),
				upserter, this.missTracker, this.recorder, this.sourceStateService, properties, this.clock);
	}

	private long alertId(String safe182Id) {
		return this.jdbc.queryForObject("SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?",
				Long.class, safe182Id);
	}

	private String precision(long alertId) {
		return this.jdbc.queryForObject("SELECT coord_precision FROM alerts WHERE alert_id = ?", String.class,
				alertId);
	}

	/** 가상 목격 지점 바로 옆에서 반경 1km로 조회한 경보 번호. */
	private List<Long> nearbyIds() {
		return this.alertQueryService.listActive(new Location(37.5667, 126.9781), 1)
			.stream()
			.map(AlertSummaryResponse::alertId)
			.toList();
	}

}
