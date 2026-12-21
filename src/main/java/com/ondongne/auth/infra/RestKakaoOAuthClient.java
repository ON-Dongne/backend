package com.ondongne.auth.infra;

import java.time.Duration;
import java.util.Map;

import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 카카오 OAuth2 토큰 교환 및 사용자 프로필 조회 구현 (research.md 2-3절).
 * 실패 시 인가 코드·시크릿·토큰·닉네임을 로그에 남기지 않는다 (FR-025).
 */
@Component
public class RestKakaoOAuthClient implements KakaoOAuthClient {

	private static final Logger log = LoggerFactory.getLogger(RestKakaoOAuthClient.class);

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

	private final AuthProperties properties;

	private final RestClient restClient;

	public RestKakaoOAuthClient(AuthProperties properties) {
		this.properties = properties;
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
		requestFactory.setReadTimeout(READ_TIMEOUT);
		this.restClient = RestClient.builder().requestFactory(requestFactory).build();
	}

	@Override
	public KakaoProfile fetchProfile(String code, String redirectUri) {
		AuthProperties.Kakao kakao = this.properties.getKakao();
		if (kakao.getClientId() == null || kakao.getClientId().isBlank()) {
			throw new BusinessException(ErrorCode.KAKAO_AUTH_FAILED);
		}
		try {
			MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
			form.add("grant_type", "authorization_code");
			form.add("client_id", kakao.getClientId());
			form.add("redirect_uri", redirectUri);
			form.add("code", code);
			if (kakao.getClientSecret() != null && !kakao.getClientSecret().isBlank()) {
				form.add("client_secret", kakao.getClientSecret());
			}

			Map<?, ?> tokenBody = this.restClient.post()
				.uri(kakao.getTokenUri())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.body(form)
				.retrieve()
				.body(Map.class);
			Object accessTokenObj = (tokenBody != null) ? tokenBody.get("access_token") : null;
			if (!(accessTokenObj instanceof String kakaoAccessToken) || kakaoAccessToken.isBlank()) {
				throw new BusinessException(ErrorCode.KAKAO_AUTH_FAILED);
			}

			Map<?, ?> userBody = this.restClient.get()
				.uri(kakao.getUserInfoUri())
				.headers((headers) -> headers.setBearerAuth(kakaoAccessToken))
				.retrieve()
				.body(Map.class);
			Object idObj = (userBody != null) ? userBody.get("id") : null;
			if (idObj == null) {
				throw new BusinessException(ErrorCode.KAKAO_AUTH_FAILED);
			}
			String nickname = extractNickname(userBody);
			return new KakaoProfile(String.valueOf(idObj), nickname);
		}
		catch (BusinessException ex) {
			throw ex;
		}
		catch (RestClientException | ClassCastException ex) {
			log.warn("kakao oauth exchange failed type={}", ex.getClass().getName());
			throw new BusinessException(ErrorCode.KAKAO_AUTH_FAILED);
		}
	}

	private static String extractNickname(Map<?, ?> userBody) {
		Object accountObj = userBody.get("kakao_account");
		if (accountObj instanceof Map<?, ?> account) {
			Object profileObj = account.get("profile");
			if (profileObj instanceof Map<?, ?> profile) {
				Object nick = profile.get("nickname");
				if (nick instanceof String text && !text.isBlank()) {
					return text;
				}
			}
		}
		Object propsObj = userBody.get("properties");
		if (propsObj instanceof Map<?, ?> props) {
			Object nick = props.get("nickname");
			if (nick instanceof String text && !text.isBlank()) {
				return text;
			}
		}
		return "이웃";
	}

}
