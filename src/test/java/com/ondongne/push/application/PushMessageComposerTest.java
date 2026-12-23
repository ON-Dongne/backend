package com.ondongne.push.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.Gender;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.domain.PushDelivery;
import com.ondongne.push.domain.PushDelivery.Reached;
import com.ondongne.push.domain.PushDevice;
import com.ondongne.push.domain.PushGateway.Message;
import com.ondongne.push.domain.PushGateway.Urgency;
import com.ondongne.push.domain.PushKind;
import com.ondongne.push.support.PushTestSupport.MovableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * T026: 알림 글 (contracts/push-delivery.md 1, 2장, T-6). 값은 모두 가상이다.
 */
@DisplayName("T026 알림 글")
class PushMessageComposerTest {

	private final MovableClock clock = new MovableClock();

	private final PushMessageComposer composer = new PushMessageComposer(new PushProperties(), JsonMapper.shared(),
			this.clock);

	private final Alert alert = mock(Alert.class);

	private final MissingPerson person = mock(MissingPerson.class);

	private final Appearance appearance = mock(Appearance.class);

	@Test
	@DisplayName("아는 것을 모두 적는다")
	void fullMessage() {
		fill(78, Gender.M, "검정 반소매", "남색 반바지", "가상공원 정문", CoordPrecision.EXACT, 0.32);

		Message message = this.composer.alert(delivery(true, true), this.alert);
		JsonNode json = JsonMapper.shared().readTree(message.json());

		assertThat(json).isEqualTo(JsonMapper.shared().readTree("""
				{"v":1,"kind":"ALERT","alertId":128,"clear":[128],"silent":false,
				 "title":"[TEST] 우리 동네에서 실종된 분을 찾고 있어요",
				 "body":"78세 남성 · 검정 반소매, 남색 반바지\\n가상공원 정문 · 우리 동네에서 300m",
				 "plain":{"title":"[TEST] 우리 동네에 실종경보가 떴어요","body":"눌러서 자세히 볼 수 있어요."},
				 "released":{"title":"[TEST] 경보가 해제됐어요","body":"함께 살펴봐 주셔서 고마워요."}}"""));
		assertThat(message.ttl()).isEqualTo(Duration.ofDays(1));
		assertThat(message.urgency()).isEqualTo(Urgency.HIGH);
		assertThat(message.topic()).isEqualTo("topic");
	}

	@Test
	@DisplayName("모르는 것은 지어내지 않고 뺀다")
	void skipsUnknown() {
		fill(null, Gender.F, null, null, null, CoordPrecision.REGION, 0.3);
		assertThat(body()).isEqualTo("여성\n서울 가상구");

		fill(78, null, null, "남색 바지", null, CoordPrecision.REGION, 0.3);
		assertThat(body()).isEqualTo("78세 · 남색 바지\n서울 가상구");

		fill(78, Gender.M, "정리 전 옷", null, null, CoordPrecision.REGION, 0.3);
		given(this.appearance.getExtractStatus()).willReturn(ExtractStatus.PENDING);
		assertThat(body()).isEqualTo("78세 남성\n서울 가상구");

		fill(null, null, null, null, " ", CoordPrecision.REGION, 0.3);
		given(this.alert.getRegionName()).willReturn(null);
		assertThat(json(true).get("title").asString()).isEqualTo("우리 동네에 실종경보가 떴어요");
		assertThat(body()).isEqualTo("눌러서 자세히 볼 수 있어요.");
	}

	@Test
	@DisplayName("이름과 원문은 넣지 않는다")
	void neverIncludesNameOrRawMessage() {
		fill(78, Gender.M, "검정 반소매", null, "가상공원", CoordPrecision.EXACT, 0.3);
		given(this.person.getNameMasked()).willReturn("비○밀");
		given(this.alert.getRawMessage()).willReturn("비밀 원문");

		assertThat(new String(this.composer.alert(delivery(true, false), this.alert).json(), StandardCharsets.UTF_8))
			.doesNotContain("비○밀", "비밀 원문");
	}

	@Test
	@DisplayName("정보를 보내지 않는 휴대폰에는 제목과 내용 모두 정보가 없다")
	void withoutPerson() {
		fill(78, Gender.M, "검정 반소매", "남색 반바지", "가상공원 정문", CoordPrecision.EXACT, 0.3);

		String json = new String(this.composer.alert(delivery(false, false), this.alert).json(), StandardCharsets.UTF_8);

		assertThat(json).contains("우리 동네에 실종경보가 떴어요").doesNotContain("78", "검정", "공원", "300m");
	}

	@ParameterizedTest(name = "{0}km → {1}")
	@CsvSource({ "0, 100m", "0.04, 100m", "0.32, 300m", "0.94, 900m", "0.96, 1km", "1.42, 1.4km", "3.0, 3km" })
	@DisplayName("거리를 어림해 적는다")
	void distance(double km, String expected) {
		fill(null, null, null, null, "가상공원", CoordPrecision.EXACT, km);
		assertThat(body()).isEqualTo("가상공원 · 우리 동네에서 " + expected);
	}

	@Test
	@DisplayName("긴 글은 자르고 1900바이트를 넘지 않는다")
	void limitsLength() {
		fill(78, Gender.M, "가".repeat(500), "😀".repeat(500), "나\n".repeat(500), CoordPrecision.EXACT, 0.3);

		byte[] json = this.composer.alert(delivery(true, true), this.alert).json();

		assertThat(json.length).isLessThanOrEqualTo(PushMessageComposer.MAX_BYTES);
		assertThat(body()).contains("가".repeat(29) + "…").doesNotContain("가".repeat(30));
		assertThat(body().lines()).hasSize(2);
	}

	@ParameterizedTest(name = "{0} → 소리 없음 {1}")
	@CsvSource({ "20:59, false", "21:00, true", "06:59, true", "07:00, false" })
	@DisplayName("T-6 밤 9시부터 아침 7시까지는 소리 없이 보낸다")
	void silentAtNight(LocalTime time, boolean silent) {
		this.clock.set(LocalDate.of(2026, 12, 24).atTime(time).atZone(TimeConfig.KST).toInstant());
		fill(78, Gender.M, null, null, null, CoordPrecision.EXACT, 0.3);

		assertThat(json(true).get("silent").asBoolean()).isEqualTo(silent);
		assertThat(read(this.composer.released(delivery(true, false), List.of(1L))).get("silent").asBoolean())
			.isEqualTo(silent);
	}

	@Test
	@DisplayName("숨긴 뒤의 문구는 낮에도 소리가 없고, 해제 알림은 같은 사건을 모두 닫는다")
	void followUps() {
		Message hidden = this.composer.hidden(delivery(true, true));
		assertThat(read(hidden)).isEqualTo(JsonMapper.shared().readTree("""
				{"v":1,"kind":"HIDDEN","alertId":128,"clear":[128],"silent":true,
				 "title":"[TEST] 경보 상태가 바뀌었어요","body":"눌러서 지금 상태를 확인해 주세요."}"""));
		assertThat(hidden.ttl()).isEqualTo(Duration.ofDays(7));
		assertThat(hidden.urgency()).isEqualTo(Urgency.NORMAL);

		Message released = this.composer.released(delivery(true, false), List.of(127L, 128L));
		assertThat(read(released)).isEqualTo(JsonMapper.shared().readTree("""
				{"v":1,"kind":"RELEASED","alertId":128,"clear":[127,128],"silent":false,
				 "title":"경보가 해제됐어요","body":"함께 살펴봐 주셔서 고마워요."}"""));
		assertThat(released.ttl()).isEqualTo(Duration.ofDays(7));
		assertThat(released.urgency()).isEqualTo(Urgency.HIGH);
	}

	private void fill(Integer age, Gender gender, String top, String bottom, String place, CoordPrecision precision,
			double km) {
		given(this.alert.getMissingPerson()).willReturn(this.person);
		given(this.person.getAge()).willReturn(age);
		given(this.person.getGender()).willReturn(gender);
		given(this.person.getAppearance()).willReturn(this.appearance);
		given(this.appearance.getExtractStatus()).willReturn(ExtractStatus.SUCCESS);
		given(this.appearance.getTop()).willReturn(top);
		given(this.appearance.getBottom()).willReturn(bottom);
		given(this.alert.getRegionName()).willReturn("서울 가상구");
		given(this.alert.getLastSeenAddr()).willReturn(place);
		given(this.alert.getCoordPrecision()).willReturn(precision);
		given(this.alert.getLastSeenLat()).willReturn(BigDecimal.valueOf(37.5 + km / 111.195));
		given(this.alert.getLastSeenLng()).willReturn(BigDecimal.valueOf(127));
	}

	private String body() {
		return json(true).get("body").asString();
	}

	private JsonNode json(boolean withPerson) {
		return read(this.composer.alert(delivery(withPerson, false), this.alert));
	}

	private static JsonNode read(Message message) {
		return JsonMapper.shared().readTree(message.json());
	}

	private static PushDelivery delivery(boolean withPerson, boolean test) {
		PushDevice device = new PushDevice(1, "", "", "", "", "", "", BigDecimal.valueOf(37.5), BigDecimal.valueOf(127),
				5, false, null);
		return new PushDelivery(device, 128, "topic", withPerson, Reached.NO, PushKind.ALERT, 0, test);
	}

}
