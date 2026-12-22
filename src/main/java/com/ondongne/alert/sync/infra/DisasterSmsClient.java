package com.ondongne.alert.sync.infra;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ondongne.alert.sync.SyncProperties;
import com.ondongne.common.config.TimeConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/**
 * 행정안전부 긴급재난문자 조회 (contracts/public-sources.md 1절). 날짜({@code crtDt}) 단위로만 조회되므로 오늘(자정 직후에는
 * 어제도)을 받고, 발송 시각이 {@code since} 이후인 문자만 넘긴다. 받은 문자는 모두 넘기고 실종경보 가려내기는 수집기가 한다.
 * 키와 원문은 로그에 남기지 않는다.
 */
@Component
public class DisasterSmsClient {

	static final String PATH = "/V2/api/DSSP-IF-00247";

	/** 한 페이지 건수. 하루치가 대개 한 페이지에 들어온다. */
	static final int ROWS = 1000;

	/** 한 번에 읽는 최대 페이지 수. */
	static final int MAX_PAGES = 10;

	/** 자정 직후 이 시간 안에는 어제 날짜도 함께 받는다. */
	static final LocalTime YESTERDAY_UNTIL = LocalTime.of(0, 10);

	/**
	 * 게이트웨이 오류는 JSON이 아니라 XML로 온다(contracts/public-sources.md 1절). 그 안의 사유 코드만 꺼낸다. 예시 XML은 닫는
	 * 태그에 {@code /}가 없어서 여는 태그 뒤 숫자만 본다.
	 */
	private static final Pattern GATEWAY_REASON = Pattern.compile("<returnReasonCode>\\s*(\\d{1,4})\\s*<");

	/** 게이트웨이의 서비스 요청제한횟수 초과 코드. */
	static final String GATEWAY_RATE_LIMIT = "22";

	private static final DateTimeFormatter CRT_DT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");

	private final SyncHttpClients clients;

	private final SyncProperties properties;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	public DisasterSmsClient(SyncHttpClients clients, SyncProperties properties, JsonMapper jsonMapper, Clock clock) {
		this.clients = clients;
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/**
	 * @param since 이 시각 이후 발송된 문자만 넘긴다. {@code null}이면 받은 날짜의 문자를 모두 넘긴다
	 * @throws SourceErrorException 출처 결과 코드가 {@code 00}이 아닐 때
	 */
	public Fetched fetch(OffsetDateTime since) {
		LocalDateTime now = LocalDateTime.now(this.clock.withZone(TimeConfig.KST));
		List<LocalDate> dates = new ArrayList<>();
		if (now.toLocalTime().isBefore(YESTERDAY_UNTIL)) {
			dates.add(now.toLocalDate().minusDays(1));
		}
		dates.add(now.toLocalDate());
		int received = 0;
		List<DisasterSmsMessage> messages = new ArrayList<>();
		for (LocalDate date : dates) {
			for (int page = 1; page <= MAX_PAGES; page++) {
				JsonNode root = request(date, page);
				String code = root.path("header").path("resultCode").asString("");
				if (!"00".equals(code)) {
					throw new SourceErrorException(code.isEmpty() ? "NO_CODE" : code);
				}
				JsonNode body = root.path("body");
				for (JsonNode item : body) {
					received++;
					DisasterSmsMessage message = toMessage(item);
					if (since == null || message.createdAt() == null || message.createdAt().isAfter(since)) {
						messages.add(message);
					}
				}
				int total = root.path("totalCount").asInt(0);
				if (body.size() < ROWS || page * ROWS >= total) {
					break;
				}
			}
		}
		return new Fetched(received, messages);
	}

	private JsonNode request(LocalDate date, int page) {
		byte[] body;
		try {
			body = fetchBody(date, page);
		}
		catch (RestClientResponseException ex) {
			// 오류 상태로 온 게이트웨이 한도 초과만 따로 나눈다. 401·403 같은 다른 상태는 그대로 둬 키 오류로 남긴다.
			if (GATEWAY_RATE_LIMIT.equals(gatewayReason(ex.getResponseBodyAsByteArray()))) {
				throw new SourceErrorException(GATEWAY_RATE_LIMIT);
			}
			throw ex;
		}
		if (body == null || body.length == 0) {
			throw new IllegalArgumentException("empty response");
		}
		String gateway = gatewayReason(body);
		if (gateway != null) {
			throw new SourceErrorException(gateway);
		}
		return this.jsonMapper.readTree(body);
	}

	/**
	 * 본문이 게이트웨이 XML 오류면 사유 코드를, 코드를 못 찾으면 {@code GATEWAY}를 준다. XML이 아니면 {@code null}이다. 본문은
	 * 기록하지 않는다.
	 */
	static String gatewayReason(byte[] body) {
		if (body == null) {
			return null;
		}
		int i = 0;
		while (i < body.length && Character.isWhitespace(body[i])) {
			i++;
		}
		if (i >= body.length || body[i] != '<') {
			return null;
		}
		Matcher matcher = GATEWAY_REASON.matcher(new String(body, i, Math.min(body.length - i, 4096), StandardCharsets.UTF_8));
		return matcher.find() ? matcher.group(1) : "GATEWAY";
	}

	private byte[] fetchBody(LocalDate date, int page) {
		return this.clients.disasterSms()
			.get()
			.uri((builder) -> builder.path(PATH)
				.queryParam("serviceKey", "{serviceKey}")
				.queryParam("pageNo", "{pageNo}")
				.queryParam("numOfRows", "{numOfRows}")
				.queryParam("returnType", "json")
				.queryParam("crtDt", "{crtDt}")
				.build(Map.of("serviceKey", this.properties.getDisasterSms().getServiceKey(), "pageNo", page,
						"numOfRows", ROWS, "crtDt", date.format(DateTimeFormatter.BASIC_ISO_DATE))))
			.retrieve()
			.body(byte[].class);
	}

	private static DisasterSmsMessage toMessage(JsonNode item) {
		String sn = item.path("SN").asString("").strip();
		return new DisasterSmsMessage(sn.isEmpty() ? null : sn, blankToNull(item.path("MSG_CN").asString("")),
				blankToNull(item.path("RCPTN_RGN_NM").asString("").strip()), parse(item.path("CRT_DT").asString("")));
	}

	private static OffsetDateTime parse(String value) {
		try {
			return LocalDateTime.parse(value.strip(), CRT_DT).atZone(TimeConfig.KST).toOffsetDateTime();
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	private static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value;
	}

	/** 긴급재난문자 한 건. 일련번호·본문·발송 시각이 없을 수 있고, 그런 건은 등록하지 않는다. */
	public record DisasterSmsMessage(String sn, String content, String region, OffsetDateTime createdAt) {
	}

	/**
	 * @param received 출처가 준 문자 수(실종경보가 아닌 문자 포함)
	 * @param messages 그중 {@code since} 이후 발송된 문자
	 */
	public record Fetched(int received, List<DisasterSmsMessage> messages) {
	}

}
