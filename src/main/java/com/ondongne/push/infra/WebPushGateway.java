package com.ondongne.push.infra;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.ondongne.push.domain.PushGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 브라우저 표준 웹 푸시로 보낸다 (RFC 8030, 007 contracts/push-delivery.md 3장). 통신 예외의 글에는 알림 주소가 들어 있을 수
 * 있어 예외 이름만 남긴다.
 */
@Component
public class WebPushGateway implements PushGateway {

	private static final Logger log = LoggerFactory.getLogger(WebPushGateway.class);

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

	private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(5);

	private final VapidSigner signer;

	private final HttpClient client;

	private final Duration totalTimeout;

	@Autowired
	public WebPushGateway(VapidSigner signer) {
		this(signer, TOTAL_TIMEOUT);
	}

	WebPushGateway(VapidSigner signer, Duration totalTimeout) {
		this.signer = signer;
		this.totalTimeout = totalTimeout;
		this.client = HttpClient.newBuilder()
			.connectTimeout(CONNECT_TIMEOUT)
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
	}

	@Override
	public Result send(Target target, Message message) {
		HttpRequest request;
		try {
			request = request(target, message);
		}
		catch (GeneralSecurityException | RuntimeException ex) {
			log.warn("push request failed type={}", ex.getClass().getSimpleName());
			return Result.of(Outcome.REJECTED);
		}
		// 답의 본문은 읽지 않는다. 전체 시간은 본문까지 받는 시간이다
		CompletableFuture<HttpResponse<Void>> call = this.client.sendAsync(request,
				HttpResponse.BodyHandlers.discarding());
		try {
			return result(call.get(this.totalTimeout.toMillis(), TimeUnit.MILLISECONDS));
		}
		catch (TimeoutException ex) {
			call.cancel(true);
			return Result.of(Outcome.UNKNOWN);
		}
		catch (InterruptedException ex) {
			call.cancel(true);
			Thread.currentThread().interrupt();
			return Result.of(Outcome.UNKNOWN);
		}
		catch (ExecutionException ex) {
			Throwable cause = ex.getCause();
			log.debug("push send failed type={}", cause.getClass().getSimpleName());
			boolean neverSent = cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException;
			return Result.of(neverSent ? Outcome.REJECTED : Outcome.UNKNOWN);
		}
	}

	private HttpRequest request(Target target, Message message) throws GeneralSecurityException {
		URI endpoint = URI.create(target.endpoint());
		byte[] body = WebPushCrypto.encrypt(message.json(), target.p256dh(), target.auth());
		return HttpRequest.newBuilder(endpoint)
			.header("Authorization", this.signer.authorization(endpoint))
			.header("Content-Encoding", "aes128gcm")
			.header("Content-Type", "application/octet-stream")
			.header("TTL", Long.toString(message.ttl().toSeconds()))
			.header("Urgency", message.urgency().name().toLowerCase(Locale.ROOT))
			.header("Topic", message.topic())
			.POST(HttpRequest.BodyPublishers.ofByteArray(body))
			.build();
	}

	private static Result result(HttpResponse<Void> response) {
		int status = response.statusCode();
		if (status >= 200 && status < 300) {
			return Result.of(Outcome.ACCEPTED);
		}
		if (status == 404 || status == 410) {
			return Result.of(Outcome.GONE);
		}
		log.debug("push rejected status={}", status);
		return new Result(Outcome.REJECTED, response.headers().firstValue("Retry-After").map(WebPushGateway::seconds)
			.orElse(null));
	}

	/** 초로 적힌 값만 읽는다. 날짜로 적힌 값은 쓰지 않고 우리 간격을 따른다. */
	private static Duration seconds(String value) {
		try {
			long seconds = Long.parseLong(value.strip());
			return (seconds > 0) ? Duration.ofSeconds(seconds) : null;
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

}
