package com.ondongne.alert.sync.infra;

import java.math.BigDecimal;
import java.time.Duration;

import com.ondongne.alert.sync.SyncProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * T011: 동 이름으로 법정동과 대표 지점을 찾는다. 카카오는 부르지 않고 가짜 서버가 답한다. 이름과 좌표는 가상이다.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T011 동 이름으로 법정동 찾기")
class KakaoGeocoderRegionTest {

	private MockRestServiceServer server;

	private KakaoGeocoder geocoder;

	private SyncProperties properties;

	@BeforeEach
	void setUp() {
		RestClient.Builder kakao = SyncHttpClients.configuredBuilder(Duration.ofSeconds(3), Duration.ofSeconds(5))
			.baseUrl("http://kakao-local.test");
		this.server = MockRestServiceServer.bindTo(kakao).build();
		RestClient client = kakao.build();
		this.properties = new SyncProperties();
		this.properties.getKakaoLocal().setRestApiKey("test-kakao-key");
		this.geocoder = new KakaoGeocoder(new SyncHttpClients(client, client, client), this.properties,
				JsonMapper.builder().build());
	}

	@Test
	@DisplayName("행정동이 먼저 와도 코드가 있는 법정동을 고른다")
	void picksLegalDong() {
		respond(region("서울 가상구 가상1동", "", "37.1", "127.1") + ","
				+ region("서울 가상구 가상동", "1199910100", "37.5001234567", "127.0364"));

		assertThat(this.geocoder.findRegion("서울 가상구 가상동")).hasValue(new KakaoGeocoder.Region("1199910100",
				"서울 가상구 가상동", new BigDecimal("37.500123"), new BigDecimal("127.036400")));
	}

	@Test
	@DisplayName("읍과 면은 찾고, 리와 시군구는 고르지 않는다")
	void acceptsTownButNotVillageOrDistrict() {
		respond(region("경기 가상군 가상읍", "4199925000", "37.5", "127.5"));
		assertThat(this.geocoder.findRegion("경기 가상군 가상읍")).map(KakaoGeocoder.Region::code).hasValue("4199925000");

		setUp();
		respond(region("경기 가상군 가상읍 가상리", "4199925021", "37.5", "127.5") + ","
				+ region("경기 가상군", "4199900000", "37.5", "127.5"));
		assertThat(this.geocoder.findRegion("경기 가상군 가상읍 가상리")).isEmpty();
	}

	@Test
	@DisplayName("없는 이름과 빈 이름, 건물 주소는 빈 값이다")
	void missingNameIsEmpty() {
		respond("");
		assertThat(this.geocoder.findRegion("없는동")).isEmpty();
		assertThat(this.geocoder.findRegion(" ")).isEmpty();

		setUp();
		respond("""
				{"address_name":"서울 가상구 가상로 1","address_type":"ROAD_ADDR","address":null,"x":"127.0","y":"37.5"}""");
		assertThat(this.geocoder.findRegion("가상로 1")).isEmpty();
	}

	@Test
	@DisplayName("카카오가 답하지 않거나 키가 없으면 못 찾은 것과 구분해 예외이고, 로그와 예외에 이름이 없다")
	void failureIsNotEmpty(CapturedOutput output) {
		this.server.expect(anything()).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		assertThatThrownBy(() -> this.geocoder.findRegion("서울 비밀구 비밀동")).isInstanceOf(IllegalStateException.class)
			.hasNoCause()
			.hasMessageNotContaining("비밀동");

		setUp();
		this.server.expect(anything()).andRespond(withException(new java.net.SocketTimeoutException("비밀동")));
		assertThatThrownBy(() -> this.geocoder.findRegion("서울 비밀구 비밀동")).isInstanceOf(IllegalStateException.class);

		this.properties.getKakaoLocal().setRestApiKey("");
		assertThatThrownBy(() -> this.geocoder.findRegion("서울 비밀구 비밀동")).isInstanceOf(IllegalStateException.class);
		assertThat(output).doesNotContain("비밀동");
	}

	private void respond(String documents) {
		this.server.expect(anything())
			.andRespond(withSuccess("{\"meta\":{},\"documents\":[" + documents + "]}", MediaType.APPLICATION_JSON));
	}

	private static String region(String name, String code, String lat, String lng) {
		return """
				{"address_name":"%s","address_type":"REGION","address":{"b_code":"%s"},"x":"%s","y":"%s"}"""
			.formatted(name, code, lng, lat);
	}

}
