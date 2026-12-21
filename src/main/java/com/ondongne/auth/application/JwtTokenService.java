package com.ondongne.auth.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.ondongne.auth.api.AuthUser;
import com.ondongne.auth.domain.User;
import com.ondongne.auth.domain.UserRole;
import com.ondongne.auth.infra.AuthProperties;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

/**
 * Stateless HS256 JWT 발급·검증 (research.md 2-2절). 비밀키는 32바이트 이상이어야 한다.
 */
@Service
public class JwtTokenService {

	private static final int MIN_SECRET_BYTES = 32;

	private final JwtEncoder jwtEncoder;

	private final JwtDecoder jwtDecoder;

	private final Clock clock;

	private final long accessTokenTtlSeconds;

	public JwtTokenService(AuthProperties properties, Clock clock) {
		String secret = properties.getJwtSecret();
		byte[] keyBytes = (secret != null) ? secret.getBytes(StandardCharsets.UTF_8) : new byte[0];
		if (keyBytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException("ondongne.auth.jwt-secret must be at least 32 bytes");
		}
		SecretKey secretKey = new SecretKeySpec(keyBytes, "HmacSHA256");
		this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(secretKey));
		this.jwtDecoder = NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build();
		this.clock = clock;
		this.accessTokenTtlSeconds = properties.getAccessTokenTtlSeconds();
	}

	public String issue(User user) {
		Instant now = this.clock.instant();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(Long.toString(user.getId()))
			.issuedAt(now)
			.expiresAt(now.plusSeconds(this.accessTokenTtlSeconds))
			.claim("role", user.getRole().name())
			.build();
		return this.jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	public long accessTokenTtlSeconds() {
		return this.accessTokenTtlSeconds;
	}

	public Optional<AuthUser> parse(String token) {
		try {
			Jwt jwt = this.jwtDecoder.decode(token);
			long userId = Long.parseLong(jwt.getSubject());
			if (userId <= 0) {
				return Optional.empty();
			}
			String roleName = jwt.getClaimAsString("role");
			if (roleName == null || roleName.isBlank()) {
				return Optional.empty();
			}
			UserRole role = UserRole.valueOf(roleName);
			return Optional.of(new AuthUser(userId, role));
		}
		catch (JwtException | IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

}
