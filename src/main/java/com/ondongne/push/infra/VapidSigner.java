package com.ondongne.push.infra;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.ondongne.push.config.PushProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 우리 서버가 보냈다는 서명 (RFC 8292). 서버가 뜰 때 한 번 서명해 보고 키가 맞지 않으면 알림 기능을 끈다. 키 값은 로그에 남기지
 * 않는다.
 */
@Component
public class VapidSigner {

	private static final Logger log = LoggerFactory.getLogger(VapidSigner.class);

	/** 규격의 한도는 24시간이다. */
	private static final Duration TOKEN_TTL = Duration.ofHours(12);

	private static final Duration REUSE_FOR = Duration.ofHours(6);

	private final Clock clock;

	private final String subject;

	private final String publicKey;

	private final ECPrivateKey privateKey;

	private final Map<String, Token> tokens = new ConcurrentHashMap<>();

	public VapidSigner(PushProperties properties, Clock clock) {
		this.clock = clock;
		this.subject = properties.getSubject().strip();
		ECPrivateKey key = null;
		String reason = missing(properties);
		if (reason == null) {
			try {
				key = verified(properties);
			}
			catch (GeneralSecurityException | JOSEException | IllegalArgumentException ex) {
				reason = "KEY_MISMATCH";
			}
		}
		this.privateKey = key;
		this.publicKey = (key != null) ? properties.getPublicKey().strip() : null;
		if (reason != null) {
			log.info("push disabled reason={}", reason);
		}
	}

	private static String missing(PushProperties properties) {
		if (properties.getPublicKey().isBlank() || properties.getPrivateKey().isBlank()) {
			return "NO_KEY";
		}
		String subject = properties.getSubject().strip();
		return (subject.startsWith("https://") || subject.startsWith("mailto:")) ? null : "NO_SUBJECT";
	}

	private ECPrivateKey verified(PushProperties properties) throws GeneralSecurityException, JOSEException {
		ECPublicKey publicKey = WebPushCrypto.publicKey(WebPushCrypto.decode(properties.getPublicKey().strip()));
		ECPrivateKey privateKey = WebPushCrypto.privateKey(WebPushCrypto.decode(properties.getPrivateKey().strip()));
		SignedJWT sample = sign(privateKey, "https://push.invalid", this.clock.instant());
		if (!sample.verify(new ECDSAVerifier(publicKey))) {
			throw new GeneralSecurityException("key mismatch");
		}
		return privateKey;
	}

	public boolean enabled() {
		return this.privateKey != null;
	}

	/** 화면이 알림을 켤 때 쓰는 공개 키. 기능이 꺼져 있으면 {@code null}. */
	public String publicKey() {
		return this.publicKey;
	}

	/** {@code Authorization} 헤더 값. 같은 전달 서비스에는 만든 서명을 다시 쓴다. */
	public String authorization(URI endpoint) {
		if (!enabled()) {
			throw new IllegalStateException("push disabled");
		}
		String audience = endpoint.getScheme() + "://" + endpoint.getRawAuthority();
		Instant now = this.clock.instant();
		Token token = this.tokens.compute(audience,
				(key, old) -> (old != null && now.isBefore(old.reuseUntil())) ? old : issue(key, now));
		return "vapid t=" + token.value() + ", k=" + this.publicKey;
	}

	private Token issue(String audience, Instant now) {
		try {
			return new Token(sign(this.privateKey, audience, now).serialize(), now.plus(REUSE_FOR));
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("push sign failed");
		}
	}

	private SignedJWT sign(ECPrivateKey key, String audience, Instant now) throws JOSEException {
		JWTClaimsSet claims = new JWTClaimsSet.Builder().audience(audience)
			.expirationTime(Date.from(now.plus(TOKEN_TTL)))
			.subject(this.subject)
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).build(),
				claims);
		jwt.sign(new ECDSASigner(key));
		return jwt;
	}

	private record Token(String value, Instant reuseUntil) {
	}

}
