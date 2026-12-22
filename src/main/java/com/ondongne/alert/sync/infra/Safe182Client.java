package com.ondongne.alert.sync.infra;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import com.ondongne.alert.domain.Gender;
import com.ondongne.alert.sync.SyncProperties;
import com.ondongne.common.config.TimeConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * 경찰청 안전Dream 실종자 조회 (contracts/public-sources.md 2절). 장기 실종자까지 담은 목록이라 발생일 범위
 * ({@code detailDate1}=오늘-8일, {@code detailDate2}=오늘)로 최근분만 받는다. 페이지는 끝까지 읽고, 한 페이지라도 실패하면
 * 호출 전체가 실패다(누락을 세지 않게). 결과 코드 {@code 80}(일일 한도 초과)·{@code 99}(필수항목 누락)는
 * {@link SourceErrorException}이다. 키·실명·사진 데이터는 로그에 남기지 않는다.
 */
@Component
public class Safe182Client {

	static final String PATH = "/api/lcm/findChildList.do";

	/** 한 페이지 건수. 출처 최대값이다. */
	static final int ROWS = 100;

	/** 발생일 범위 시작(오늘에서 뺄 날수). */
	static final int RANGE_DAYS = 8;

	static final int MAX_PAGES = 10;

	private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;

	private final SyncHttpClients clients;

	private final SyncProperties properties;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	public Safe182Client(SyncHttpClients clients, SyncProperties properties, JsonMapper jsonMapper, Clock clock) {
		this.clients = clients;
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/** @throws SourceErrorException 출처 결과 코드가 {@code 00}이 아닐 때 */
	public Fetched fetchRecent() {
		LocalDate today = LocalDate.now(this.clock.withZone(TimeConfig.KST));
		List<Safe182Person> persons = new ArrayList<>();
		int total = 0;
		for (int page = 1; page <= MAX_PAGES; page++) {
			JsonNode root = request(today.minusDays(RANGE_DAYS), today, page);
			String code = root.path("result").asString("");
			if (!"00".equals(code)) {
				throw new SourceErrorException(code.isEmpty() ? "NO_CODE" : code);
			}
			total = root.path("totalCount").asInt(0);
			JsonNode list = root.path("list");
			for (JsonNode item : list) {
				persons.add(toPerson(item));
			}
			if (list.size() < ROWS || persons.size() >= total) {
				break;
			}
		}
		return new Fetched(total, persons);
	}

	private JsonNode request(LocalDate from, LocalDate to, int page) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("esntlId", this.properties.getSafe182().getEsntlId());
		form.add("authKey", this.properties.getSafe182().getAuthKey());
		form.add("rowSize", String.valueOf(ROWS));
		form.add("page", String.valueOf(page));
		form.add("detailDate1", from.format(DATE));
		form.add("detailDate2", to.format(DATE));
		byte[] body = this.clients.safe182()
			.post()
			.uri(PATH)
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.body(form)
			.retrieve()
			.body(byte[].class);
		if (body == null || body.length == 0) {
			throw new IllegalArgumentException("empty response");
		}
		return this.jsonMapper.readTree(body);
	}

	private static Safe182Person toPerson(JsonNode item) {
		String id = item.path("msspsnIdntfccd").asString("").strip();
		return new Safe182Person(id.isEmpty() ? null : id, text(item, "nm"), gender(text(item, "sexdstnDscd")),
				age(item), date(text(item, "occrde")), text(item, "occrAdres"), text(item, "alldressingDscd"),
				text(item, "etcSpfeatr"), text(item, "tknphotoFile"));
	}

	private static String text(JsonNode item, String field) {
		String value = item.path(field).asString("");
		return value.isBlank() ? null : value.strip();
	}

	private static Gender gender(String value) {
		if (value == null) {
			return null;
		}
		if (value.startsWith("남")) {
			return Gender.M;
		}
		return value.startsWith("여") ? Gender.F : null;
	}

	/** 발생 당시 나이({@code age}). 없으면 현재 나이({@code ageNow}). 0~120만 받는다. */
	private static Integer age(JsonNode item) {
		for (String field : new String[] { "age", "ageNow" }) {
			String value = item.path(field).asString("").strip();
			if (value.matches("\\d{1,3}")) {
				int age = Integer.parseInt(value);
				if (age <= 120) {
					return age;
				}
			}
		}
		return null;
	}

	private static LocalDate date(String value) {
		if (value == null) {
			return null;
		}
		try {
			return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	/**
	 * 안전Dream 실종자 한 건. {@code name}은 실명이라 저장 전에 가려야 하고 어디에도 남기지 않는다. {@code photoBase64}는
	 * 본문 안 사진 데이터다.
	 */
	public record Safe182Person(String id, String name, Gender gender, Integer age, LocalDate occurredOn,
			String address, String clothing, String features, String photoBase64) {

		@Override
		public String toString() {
			return "Safe182Person[id=" + this.id + "]";
		}

	}

	/**
	 * @param total 출처가 알려 준 전체 건수
	 * @param persons 받은 실종자
	 */
	public record Fetched(int total, List<Safe182Person> persons) {

		/**
		 * 출처가 알려 준 전체 건수를 모두 받았는지. 덜 받은 회차는 누락을 세지 않는다(research 3-4, FR-017).
		 */
		public boolean complete() {
			return this.persons.size() >= this.total;
		}

	}

}
