package com.ondongne.push.infra;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.ondongne.push.domain.PushGateway.Message;
import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.domain.PushGateway.Result;
import com.ondongne.push.domain.PushGateway.Target;
import com.ondongne.push.domain.PushGateway.Urgency;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T007: 전달 서비스로 보내는 요청과 응답 구분. 이 PC에 띄운 가짜 서버만 부른다.
 */
@DisplayName("T007 전달 서비스로 보내기")
class WebPushGatewayTest {

	private final PushTestKeys keys = PushTestKeys.create();

	private final PushTestKeys phone = PushTestKeys.create();

	private final CountDownLatch release = new CountDownLatch(1);

	private HttpServer server;

	@BeforeEach
	void start() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		this.server.start();
	}

	@AfterEach
	void stop() {
		this.release.countDown();
		this.server.stop(0);
	}

	@Test
	@DisplayName("헤더와 암호화한 본문을 POST로 보낸다")
	void sendsEncryptedRequest() {
		AtomicReference<Headers> headers = new AtomicReference<>();
		AtomicReference<byte[]> body = new AtomicReference<>();
		AtomicReference<String> method = new AtomicReference<>();
		this.server.createContext("/send", (exchange) -> {
			method.set(exchange.getRequestMethod());
			headers.set(exchange.getRequestHeaders());
			body.set(exchange.getRequestBody().readAllBytes());
			exchange.sendResponseHeaders(201, -1);
			exchange.close();
		});

		assertThat(send(Duration.ofSeconds(5)).outcome()).isEqualTo(Outcome.ACCEPTED);
		assertThat(method.get()).isEqualTo("POST");
		assertThat(headers.get().getFirst("Authorization")).startsWith("vapid t=").endsWith("k=" + this.keys.publicKey());
		assertThat(headers.get().getFirst("Content-Encoding")).isEqualTo("aes128gcm");
		assertThat(headers.get().getFirst("Content-Type")).isEqualTo("application/octet-stream");
		assertThat(headers.get().getFirst("TTL")).isEqualTo("86400");
		assertThat(headers.get().getFirst("Urgency")).isEqualTo("high");
		assertThat(headers.get().getFirst("Topic")).isEqualTo("random-topic");
		assertThat(body.get()).hasSize(2150);
		assertThat(new String(body.get(), StandardCharsets.UTF_8)).doesNotContain("가상");
	}

	@ParameterizedTest(name = "{0} → {1}")
	@CsvSource({ "200, ACCEPTED", "201, ACCEPTED", "404, GONE", "410, GONE", "400, REJECTED", "403, REJECTED",
			"413, REJECTED", "429, REJECTED", "500, REJECTED", "503, REJECTED" })
	@DisplayName("응답 코드를 구분한다")
	void classifiesStatus(int status, Outcome expected) {
		respond(status, null, null);

		assertThat(send(Duration.ofSeconds(5))).isEqualTo(Result.of(expected));
	}

	@Test
	@DisplayName("Retry-After는 초로 적힌 것만 읽는다")
	void readsRetryAfter() {
		respond(429, "Retry-After", "120");
		assertThat(send(Duration.ofSeconds(5)).retryAfter()).isEqualTo(Duration.ofMinutes(2));

		this.server.removeContext("/send");
		respond(503, "Retry-After", "Wed, 23 Dec 2026 07:28:00 GMT");
		assertThat(send(Duration.ofSeconds(5)).retryAfter()).isNull();
	}

	@Test
	@DisplayName("다른 곳으로 넘기는 응답을 따라가지 않는다")
	void doesNotFollowRedirects() {
		AtomicInteger redirected = new AtomicInteger();
		this.server.createContext("/other", (exchange) -> {
			redirected.incrementAndGet();
			exchange.sendResponseHeaders(201, -1);
			exchange.close();
		});
		respond(307, "Location", "/other");

		assertThat(send(Duration.ofSeconds(5)).outcome()).isEqualTo(Outcome.REJECTED);
		assertThat(redirected).hasValue(0);
	}

	@Test
	@DisplayName("제한 시간 안에 답이 없으면 받았는지 모르는 것으로 본다")
	void timeoutIsUnknown() {
		this.server.createContext("/send", (exchange) -> {
			await();
			exchange.close();
		});
		long started = System.nanoTime();

		assertThat(send(Duration.ofMillis(300)).outcome()).isEqualTo(Outcome.UNKNOWN);
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
	}

	@Test
	@DisplayName("연결하지 못했거나 키가 틀리면 받지 않은 것으로 본다")
	void neverSentIsRejected() {
		int port = this.server.getAddress().getPort();
		this.server.stop(0);
		Target closed = new Target("http://127.0.0.1:" + port + "/send", this.phone.publicKey(), "BTBZMqHH6r4Tts7J_aSIgg");
		assertThat(gateway(Duration.ofSeconds(5)).send(closed, message()).outcome()).isEqualTo(Outcome.REJECTED);

		Target badKey = new Target("http://127.0.0.1:" + port + "/send", PushTestKeys.offCurve(), "BTBZMqHH6r4Tts7J_aSIgg");
		assertThat(gateway(Duration.ofSeconds(5)).send(badKey, message()).outcome()).isEqualTo(Outcome.REJECTED);
	}

	@Test
	@DisplayName("받을 휴대폰과 내용은 글자로 바꿔도 보이지 않는다")
	void hidesValuesInText() {
		assertThat(new Target("https://push.test/secret", "key", "auth")).hasToString("Target[***]");
		assertThat(message()).hasToString("Message[***]");
	}

	private void respond(int status, String header, String value) {
		this.server.createContext("/send", (exchange) -> {
			exchange.getRequestBody().readAllBytes();
			if (header != null) {
				exchange.getResponseHeaders().set(header, value);
			}
			exchange.sendResponseHeaders(status, -1);
			exchange.close();
		});
	}

	private Result send(Duration timeout) {
		Target target = new Target("http://127.0.0.1:" + this.server.getAddress().getPort() + "/send",
				this.phone.publicKey(), "BTBZMqHH6r4Tts7J_aSIgg");
		return gateway(timeout).send(target, message());
	}

	private WebPushGateway gateway(Duration timeout) {
		return new WebPushGateway(
				WebPushCryptoTest.signer(this.keys.publicKey(), this.keys.privateKey(), "https://ondongne.test"), timeout);
	}

	private static Message message() {
		return new Message("{\"title\":\"가상 알림\"}".getBytes(StandardCharsets.UTF_8), Duration.ofDays(1), Urgency.HIGH,
				"random-topic");
	}

	private void await() {
		try {
			this.release.await(5, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
