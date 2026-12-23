package com.ondongne.push.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.Gender;
import com.ondongne.alert.domain.GeoDistance;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.domain.PushDelivery;
import com.ondongne.push.domain.PushDevice;
import com.ondongne.push.domain.PushGateway.Message;
import com.ondongne.push.domain.PushGateway.Urgency;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/**
 * 알림 글 만들기 (007 contracts/push-delivery.md 1, 2장). 보낼 때마다 지금 경보로 만들고 저장하지 않는다. 이름, 사진 주소, 경보
 * 원문은 넣지 않는다.
 */
@Component
public class PushMessageComposer {

	static final int MAX_BYTES = 1900;

	private static final int MAX_CLOTHING = 30;

	private static final int MAX_PLACE = 40;

	private static final Duration ALERT_TTL = Duration.ofDays(1);

	private static final Duration FOLLOW_UP_TTL = Duration.ofDays(7);

	private static final String PERSON_TITLE = "우리 동네에서 실종된 분을 찾고 있어요";

	private static final Text PLAIN = new Text("우리 동네에 실종경보가 떴어요", "눌러서 자세히 볼 수 있어요.");

	private static final Text HIDDEN = new Text("경보 상태가 바뀌었어요", "눌러서 지금 상태를 확인해 주세요.");

	private static final Text RELEASED = new Text("경보가 해제됐어요", "함께 살펴봐 주셔서 고마워요.");

	private final PushProperties properties;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	public PushMessageComposer(PushProperties properties, JsonMapper jsonMapper, Clock clock) {
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/** @param alert 실종자와 착의까지 읽은 지금 경보 */
	public Message alert(PushDelivery delivery, Alert alert) {
		String body = delivery.withPerson() ? body(alert, delivery.device()) : "";
		Text shown = body.isEmpty() ? PLAIN : new Text(PERSON_TITLE, body);
		byte[] json = alertJson(delivery, shown);
		if (json.length > MAX_BYTES) {
			json = alertJson(delivery, PLAIN);
		}
		return new Message(json, ALERT_TTL, Urgency.HIGH, delivery.topic());
	}

	private byte[] alertJson(PushDelivery delivery, Text shown) {
		Map<String, Object> json = base(delivery, "ALERT", List.of(delivery.alertId()), night(), shown);
		json.put("plain", text(delivery, PLAIN));
		json.put("released", text(delivery, RELEASED));
		return this.jsonMapper.writeValueAsBytes(json);
	}

	/** 낮에도 소리 없이 보낸다. */
	public Message hidden(PushDelivery delivery) {
		return new Message(
				this.jsonMapper.writeValueAsBytes(base(delivery, "HIDDEN", List.of(delivery.alertId()), true, HIDDEN)),
				FOLLOW_UP_TTL, Urgency.NORMAL, delivery.topic());
	}

	/** @param incidentAlertIds 같은 사건의 모든 경보. 떠 있으면 함께 닫는다 */
	public Message released(PushDelivery delivery, List<Long> incidentAlertIds) {
		return new Message(
				this.jsonMapper.writeValueAsBytes(base(delivery, "RELEASED", incidentAlertIds, night(), RELEASED)),
				FOLLOW_UP_TTL, Urgency.HIGH, delivery.topic());
	}

	private static Map<String, Object> base(PushDelivery delivery, String kind, List<Long> clear, boolean silent,
			Text shown) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("v", 1);
		json.put("kind", kind);
		json.put("alertId", delivery.alertId());
		json.put("clear", clear);
		json.put("silent", silent);
		json.putAll(text(delivery, shown));
		return json;
	}

	private static Map<String, String> text(PushDelivery delivery, Text shown) {
		Map<String, String> json = new LinkedHashMap<>();
		json.put("title", delivery.test() ? "[TEST] " + shown.title() : shown.title());
		json.put("body", shown.body());
		return json;
	}

	/** 보내는 순간의 한국 시각이 밤이면 소리 없이 보낸다(FR-013). */
	private boolean night() {
		LocalTime now = LocalTime.ofInstant(this.clock.instant(), TimeConfig.KST);
		return !now.isBefore(this.properties.getNightStart()) || now.isBefore(this.properties.getNightEnd());
	}

	/** 첫 줄은 나이와 성별, 옷이고 둘째 줄은 장소와 거리다. 모르는 것은 뺀다. */
	private static String body(Alert alert, PushDevice device) {
		return joined("\n", joined(" · ", person(alert.getMissingPerson()), clothing(alert.getMissingPerson())),
				joined(" · ", place(alert), distance(alert, device)));
	}

	private static String person(MissingPerson person) {
		if (person == null) {
			return null;
		}
		String age = (person.getAge() != null) ? person.getAge() + "세" : null;
		String gender = (person.getGender() == null) ? null : (person.getGender() == Gender.M) ? "남성" : "여성";
		return joined(" ", age, gender);
	}

	private static String clothing(MissingPerson person) {
		Appearance appearance = (person != null) ? person.getAppearance() : null;
		if (appearance == null || appearance.getExtractStatus() != ExtractStatus.SUCCESS) {
			return null;
		}
		return joined(", ", shorten(appearance.getTop(), MAX_CLOTHING), shorten(appearance.getBottom(), MAX_CLOTHING));
	}

	private static String place(Alert alert) {
		String place = shorten(alert.getLastSeenAddr(), MAX_PLACE);
		return (place != null) ? place : shorten(alert.getRegionName(), MAX_PLACE);
	}

	private static String distance(Alert alert, PushDevice device) {
		if (alert.getCoordPrecision() != CoordPrecision.EXACT) {
			return null;
		}
		double kilometers = GeoDistance.kilometers(device.regionLat().doubleValue(), device.regionLng().doubleValue(),
				alert.getLastSeenLat().doubleValue(), alert.getLastSeenLng().doubleValue());
		long hundredMeters = Math.max(1, Math.round(kilometers * 10));
		String text = (hundredMeters < 10) ? hundredMeters * 100 + "m"
				: String.format(Locale.ROOT, "%.1fkm", hundredMeters / 10.0).replace(".0km", "km");
		return "우리 동네에서 " + text;
	}

	private static String shorten(String value, int maxLength) {
		if (value == null) {
			return null;
		}
		String text = value.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
		if (text.isEmpty()) {
			return null;
		}
		return (text.codePointCount(0, text.length()) <= maxLength) ? text
				: text.substring(0, text.offsetByCodePoints(0, maxLength - 1)) + "…";
	}

	/** 비어 있는 것을 빼고 잇는다. 모두 비었으면 빈 글자다. */
	private static String joined(String separator, String... parts) {
		return Stream.of(parts)
			.filter(Objects::nonNull)
			.filter((part) -> !part.isEmpty())
			.collect(Collectors.joining(separator));
	}

	private record Text(String title, String body) {
	}

}
