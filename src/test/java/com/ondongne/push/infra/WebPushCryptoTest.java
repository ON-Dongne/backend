package com.ondongne.push.infra;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.ondongne.push.config.PushProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T006: 내용 암호화(RFC 8291)와 서명(RFC 8292). 예시 값은 RFC에 공개된 것이다.
 */
@DisplayName("T006 알림 암호화와 서명")
class WebPushCryptoTest {

	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00Z");

	private static final String USER_KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";

	private static final String USER_AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	@Test
	@DisplayName("RFC 8291 5장 예시와 결과가 같다")
	void matchesRfcExample() throws Exception {
		byte[] body = WebPushCrypto.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.US_ASCII),
				0, WebPushCrypto.decode(USER_KEY), WebPushCrypto.decode(USER_AUTH),
				WebPushCrypto.privateKey(WebPushCrypto.decode("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")),
				WebPushCrypto.decode(
						"BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"),
				WebPushCrypto.decode("DGv6ra1nlYgDCS1FRnbzlw"));

		assertThat(WebPushCrypto.encode(body)).isEqualTo(
				"DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN");
	}

	@Test
	@DisplayName("글의 길이가 달라도 보내는 길이는 같고, 같은 글도 보낼 때마다 다르다")
	void hidesLength() throws Exception {
		byte[] shortBody = WebPushCrypto.encrypt(new byte[10], USER_KEY, USER_AUTH);
		byte[] longBody = WebPushCrypto.encrypt(new byte[1900], USER_KEY, USER_AUTH);

		assertThat(shortBody).hasSize(2150).hasSameSizeAs(longBody);
		assertThat(WebPushCrypto.encrypt(new byte[10], USER_KEY, USER_AUTH)).isNotEqualTo(shortBody);
		assertThatThrownBy(() -> WebPushCrypto.encrypt(new byte[2048], USER_KEY, USER_AUTH))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("곡선 위에 없는 공개 키는 거절한다")
	void rejectsKeyOffCurve() {
		assertThatThrownBy(() -> WebPushCrypto.publicKey(WebPushCrypto.decode(PushTestKeys.offCurve())))
			.isInstanceOf(java.security.GeneralSecurityException.class);
	}

	@Test
	@DisplayName("서명은 공개 키로 확인되고 aud는 전달 서비스, sub는 사이트 주소, exp는 24시간 안이다")
	void signsForEachService() throws Exception {
		PushTestKeys keys = PushTestKeys.create();
		VapidSigner signer = signer(keys.publicKey(), keys.privateKey(), "https://ondongne.test");

		String header = signer.authorization(URI.create("https://push.example.net/send/abc?x=1"));
		assertThat(header).startsWith("vapid t=").endsWith(", k=" + keys.publicKey());
		SignedJWT jwt = SignedJWT.parse(header.substring("vapid t=".length(), header.indexOf(", k=")));

		assertThat(jwt.verify(new ECDSAVerifier(WebPushCrypto.publicKey(WebPushCrypto.decode(keys.publicKey()))))).isTrue();
		assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("https://push.example.net");
		assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("https://ondongne.test");
		assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant()).isAfter(NOW)
			.isBeforeOrEqualTo(NOW.plus(Duration.ofHours(24)));
		assertThat(signer.authorization(URI.create("https://push.example.net/send/other"))).isEqualTo(header);
	}

	@Test
	@DisplayName("키가 없거나 서로 맞지 않거나 사이트 주소가 없으면 기능을 끈다")
	void disabledWithoutUsableKeys() {
		PushTestKeys keys = PushTestKeys.create();

		assertThat(signer(keys.publicKey(), keys.privateKey(), "https://ondongne.test").enabled()).isTrue();
		assertThat(signer("", "", "https://ondongne.test").enabled()).isFalse();
		assertThat(signer(keys.publicKey(), PushTestKeys.create().privateKey(), "https://ondongne.test").enabled())
			.isFalse();
		assertThat(signer("not a key", keys.privateKey(), "https://ondongne.test").enabled()).isFalse();
		VapidSigner noSubject = signer(keys.publicKey(), keys.privateKey(), "");
		assertThat(noSubject.enabled()).isFalse();
		assertThat(noSubject.publicKey()).isNull();
	}

	static VapidSigner signer(String publicKey, String privateKey, String subject) {
		PushProperties properties = new PushProperties();
		properties.setPublicKey(publicKey);
		properties.setPrivateKey(privateKey);
		properties.setSubject(subject);
		return new VapidSigner(properties, Clock.fixed(NOW, ZoneOffset.UTC));
	}

}
