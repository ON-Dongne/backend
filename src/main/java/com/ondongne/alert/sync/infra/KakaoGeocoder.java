package com.ondongne.alert.sync.infra;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.sync.SyncProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * 목격 장소를 카카오 로컬 주소 검색으로 좌표로 바꾼다 (contracts/public-sources.md 3절, research 2-2, FR-013~015).
 * <ol>
 * <li>장소를 찾으면 첫 결과 좌표로 {@link CoordPrecision#EXACT}</li>
 * <li>못 찾으면 발송 지역 이름으로 다시 찾아 {@link CoordPrecision#REGION}(대략 위치)</li>
 * <li>둘 다 없으면 {@link CoordPrecision#NONE}</li>
 * </ol>
 * 호출이 실패하면(오류 응답, 시간 초과, 해석 실패) 다음 단계로 넘어가지 않고 {@code NONE}을 돌려준다. 수집기가 다음 수집에서 다시
 * 찾는다. 키가 없으면 부르지 않는다. 검색어와 좌표는 로그에 남기지 않는다(요청 로그는 {@link SyncHttpClients}가 검색어를 가린다).
 */
@Component
public class KakaoGeocoder {

	private static final Logger log = LoggerFactory.getLogger(KakaoGeocoder.class);

	public static final String PATH = "/v2/local/search/address.json";

	/** data-model.md {@code alerts.last_seen_lat}·{@code last_seen_lng} 소수 자릿수. */
	private static final int SCALE = 6;

	private final SyncHttpClients clients;

	private final SyncProperties properties;

	private final JsonMapper jsonMapper;

	public KakaoGeocoder(SyncHttpClients clients, SyncProperties properties, JsonMapper jsonMapper) {
		this.clients = clients;
		this.properties = properties;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * @param place 원문 목격 장소. 모르면 {@code null}
	 * @param region 발송 지역(시군구) 이름. 여러 지역이면 첫 지역을 쓴다. 모르면 {@code null}
	 * @return 찾은 좌표와 정확도. 못 찾았거나 호출이 실패하면 {@link Alert.Coordinates#none()}
	 */
	public Alert.Coordinates locate(String place, String region) {
		if (!this.properties.getKakaoLocal().hasKey()) {
			return Alert.Coordinates.none();
		}
		String placeQuery = blankToNull(place);
		String regionQuery = regionQuery(region);
		try {
			if (placeQuery != null) {
				Optional<Point> exact = search(placeQuery);
				if (exact.isPresent()) {
					return exact.get().as(CoordPrecision.EXACT);
				}
			}
			// 안전Dream처럼 장소와 지역이 같은 글이면 같은 검색을 되풀이하지 않는다
			if (regionQuery != null && !regionQuery.equals(placeQuery)) {
				Optional<Point> approx = search(regionQuery);
				if (approx.isPresent()) {
					return approx.get().as(CoordPrecision.REGION);
				}
			}
			return Alert.Coordinates.none();
		}
		catch (RuntimeException ex) {
			log.warn("kakao geocode failed type={}", ex.getClass().getSimpleName());
			return Alert.Coordinates.none();
		}
	}

	private Optional<Point> search(String query) {
		byte[] body = this.clients.kakaoLocal()
			.get()
			.uri((builder) -> builder.path(PATH).queryParam("query", "{query}").build(query))
			.header(HttpHeaders.AUTHORIZATION, "KakaoAK " + this.properties.getKakaoLocal().getRestApiKey())
			.retrieve()
			.body(byte[].class);
		if (body == null || body.length == 0) {
			throw new IllegalArgumentException("empty response");
		}
		JsonNode documents = this.jsonMapper.readTree(body).path("documents");
		if (!documents.isArray()) {
			throw new IllegalArgumentException("no documents");
		}
		if (documents.isEmpty()) {
			return Optional.empty();
		}
		return Point.of(documents.get(0));
	}

	/**
	 * 발송 지역 이름을 검색어로 다듬는다. 여러 지역이 쉼표로 오면 첫 지역만 쓰고, 끝의 "전체"(예: "서울특별시 전체")를 뗀다.
	 */
	static String regionQuery(String region) {
		String value = blankToNull(region);
		if (value == null) {
			return null;
		}
		String first = value.split(",", 2)[0].strip();
		if (first.endsWith(" 전체")) {
			first = first.substring(0, first.length() - " 전체".length()).strip();
		}
		return first.isEmpty() ? null : first;
	}

	private static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value.strip();
	}

	/** 검색 결과 한 곳. {@code x}가 경도, {@code y}가 위도다. */
	private record Point(BigDecimal lat, BigDecimal lng) {

		static Optional<Point> of(JsonNode document) {
			try {
				BigDecimal lng = new BigDecimal(document.path("x").asString("").strip()).setScale(SCALE,
						RoundingMode.HALF_UP);
				BigDecimal lat = new BigDecimal(document.path("y").asString("").strip()).setScale(SCALE,
						RoundingMode.HALF_UP);
				if (lat.abs().compareTo(BigDecimal.valueOf(90)) > 0 || lng.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
					return Optional.empty();
				}
				return Optional.of(new Point(lat, lng));
			}
			catch (NumberFormatException ex) {
				return Optional.empty();
			}
		}

		Alert.Coordinates as(CoordPrecision precision) {
			return new Alert.Coordinates(this.lat, this.lng, precision);
		}

	}

}
