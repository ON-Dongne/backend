package com.ondongne.alert.sync.infra;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ondongne.alert.sync.SyncProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 출처별 HTTP 클라이언트 (research 5절, contracts/public-sources.md). 연결 3초, 응답 10초(카카오 5초) 제한이고 같은 주기 안에서
 * 다시 시도하지 않는다. 요청 로그에는 주소만 남기고 키 파라미터 값과 인증 헤더는 가린다(FR-009).
 */
@Component
public class SyncHttpClients {

	private static final Logger log = LoggerFactory.getLogger(SyncHttpClients.class);

	/** 값을 가리는 쿼리 파라미터 이름(소문자). 공공 API 키 이름이 확정되면 여기에 더한다. */
	/**
	 * 로그에 값을 그대로 남겨도 되는 쿼리 파라미터(쪽 번호·건수·형식·조회 날짜). 그 밖의 값은 키, 주소 검색어, 좌표일 수 있어 모두
	 * 가린다(FR-009, SC-005).
	 */
	static final Set<String> LOGGABLE_PARAMS = Set.of("pageno", "numofrows", "returntype", "crtdt", "page", "size",
			"rowsize");

	private static final Pattern QUERY_PARAM = Pattern.compile("([^&=]+)=([^&]*)");

	private final RestClient disasterSms;

	private final RestClient safe182;

	private final RestClient kakaoLocal;

	@Autowired
	public SyncHttpClients(SyncProperties properties) {
		this(configuredBuilder(properties.getConnectTimeout(), properties.getReadTimeout())
			.baseUrl(properties.getDisasterSms().getBaseUrl())
			.build(),
				configuredBuilder(properties.getConnectTimeout(), properties.getReadTimeout())
					.baseUrl(properties.getSafe182().getBaseUrl())
					.build(),
				configuredBuilder(properties.getConnectTimeout(), properties.getKakaoLocal().getReadTimeout())
					.baseUrl(properties.getKakaoLocal().getBaseUrl())
					.build());
	}

	/** 테스트가 {@code MockRestServiceServer}에 묶은 클라이언트를 넣을 때 쓴다. */
	public SyncHttpClients(RestClient disasterSms, RestClient safe182, RestClient kakaoLocal) {
		this.disasterSms = disasterSms;
		this.safe182 = safe182;
		this.kakaoLocal = kakaoLocal;
	}

	/**
	 * 제한 시간과 키를 가린 요청 로그를 붙인 빌더. 테스트는 이 빌더를 {@code MockRestServiceServer.bindTo(...)}로 묶어 요청
	 * 팩토리만 바꾼다.
	 */
	public static RestClient.Builder configuredBuilder(Duration connectTimeout, Duration readTimeout) {
		HttpClient httpClient = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(connectTimeout)
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(readTimeout);
		return RestClient.builder().requestFactory(requestFactory).requestInterceptor(new MaskedLogInterceptor());
	}

	public RestClient disasterSms() {
		return this.disasterSms;
	}

	public RestClient safe182() {
		return this.safe182;
	}

	public RestClient kakaoLocal() {
		return this.kakaoLocal;
	}

	/**
	 * 로그용 주소. {@link #LOGGABLE_PARAMS}가 아닌 쿼리 값(키, 검색어, 좌표 등)을 {@code ***}로 바꾼다. 경로·호스트는 그대로 둔다.
	 */
	public static String masked(URI uri) {
		String query = uri.getRawQuery();
		String base = uri.getScheme() + "://" + uri.getRawAuthority() + ((uri.getRawPath() != null) ? uri.getRawPath() : "");
		if (query == null || query.isEmpty()) {
			return base;
		}
		Matcher matcher = QUERY_PARAM.matcher(query);
		StringBuilder out = new StringBuilder();
		while (matcher.find()) {
			String name = matcher.group(1);
			String value = LOGGABLE_PARAMS.contains(name.toLowerCase(Locale.ROOT)) ? matcher.group(2) : "***";
			matcher.appendReplacement(out, Matcher.quoteReplacement(name + "=" + value));
		}
		matcher.appendTail(out);
		return base + "?" + out;
	}

	/** 요청 주소(키 가림), 상태, 걸린 시간만 남긴다. 헤더와 본문은 남기지 않는다. */
	static final class MaskedLogInterceptor implements ClientHttpRequestInterceptor {

		@Override
		public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
				throws IOException {
			long started = System.nanoTime();
			String target = masked(request.getURI());
			try {
				ClientHttpResponse response = execution.execute(request, body);
				log.debug("sync http {} {} status={} took={}ms", request.getMethod(), target,
						response.getStatusCode().value(), (System.nanoTime() - started) / 1_000_000);
				return response;
			}
			catch (IOException ex) {
				log.debug("sync http {} {} failed type={} took={}ms", request.getMethod(), target,
						ex.getClass().getSimpleName(), (System.nanoTime() - started) / 1_000_000);
				throw ex;
			}
		}

	}

}
