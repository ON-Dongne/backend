package com.ondongne.alert.infra;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.ondongne.alert.domain.ExtractedAppearance;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 추출 요청 모양과 실패 처리(contracts/appearance-extraction.md)를 이 컴퓨터 안의 가짜 서버로 확인한다. 실제 모델은 부르지 않는다.
 */
@DisplayName("착의 추출 호출")
class OpenAiAppearanceExtractorTest {

	private static final String RAW = "가상 원문. 170cm, 빨간 후드티";

	private final JsonMapper jsonMapper = JsonMapper.builder().build();

	private final AtomicInteger calls = new AtomicInteger();

	private final AtomicReference<String> requestBody = new AtomicReference<>();

	private final AtomicReference<String> requestLine = new AtomicReference<>();

	private volatile int status = 200;

	private volatile String response = "";

	private volatile long delayMs = 0;

	private HttpServer server;

	@BeforeEach
	void startServer() throws IOException {
		this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		this.server.createContext("/", (exchange) -> {
			this.calls.incrementAndGet();
			this.requestLine.set(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
					+ exchange.getRequestHeaders().getFirst("Authorization"));
			this.requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			try {
				Thread.sleep(this.delayMs);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			byte[] bytes = this.response.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(this.status, bytes.length);
			exchange.getResponseBody().write(bytes);
			exchange.close();
		});
		this.server.start();
	}

	@AfterEach
	void stopServer() {
		this.server.stop(0);
	}

	@Test
	@DisplayName("바꾼 주소로 원문만 strict 스키마와 함께 보내고 여섯 항목을 읽는다")
	void sendsStrictSchemaAndParses() {
		this.response = completed("""
				{"heightCm":170,"bodyType":null,"top":"빨간 후드티","bottom":null,"shoes":null,"features":null}""");

		assertThat(extractor("test-key").extract(RAW))
			.contains(new ExtractedAppearance(170, null, "빨간 후드티", null, null, null));

		assertThat(this.requestLine.get()).isEqualTo("POST /relay/v1/responses Bearer test-key");
		JsonNode sent = this.jsonMapper.readTree(this.requestBody.get());
		assertThat(sent.get("input").asString()).isEqualTo(RAW);
		assertThat(sent.at("/reasoning/effort").asString()).isEqualTo("none");
		assertThat(sent.at("/text/format/strict").asBoolean()).isTrue();
		assertThat(sent.at("/text/format/schema/additionalProperties").asBoolean()).isFalse();
		assertThat(sent.at("/text/format/schema/required").size()).isEqualTo(6);
	}

	@Test
	@DisplayName("비정상 응답과 스키마 불일치는 실패이고 다시 부르지 않는다")
	void badResponsesFailWithoutRetry() {
		OpenAiAppearanceExtractor extractor = extractor("test-key");

		this.status = 500;
		this.response = "{}";
		assertThat(extractor.extract(RAW)).isEmpty();
		assertThat(this.calls).hasValue(1);

		this.status = 200;
		this.response = "not json";
		assertThat(extractor.extract(RAW)).isEmpty();
		this.response = completed("{\"heightCm\":170}");
		assertThat(extractor.extract(RAW)).isEmpty();
		this.response = completed("""
				{"heightCm":"170","bodyType":null,"top":null,"bottom":null,"shoes":null,"features":null}""");
		assertThat(extractor.extract(RAW)).isEmpty();
		assertThat(this.calls).hasValue(4);
	}

	@Test
	@DisplayName("제한 시간을 넘기면 실패로 끝난다")
	void timesOut() {
		this.delayMs = 1_500;
		this.response = completed("{}");
		long started = System.nanoTime();
		assertThat(extractor("test-key").extract(RAW)).isEmpty();
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_400));
	}

	@Test
	@DisplayName("키가 비어 있으면 부르지 않고 실패로 끝난다")
	void emptyKeyIsFailure() {
		assertThat(extractor("").extract(RAW)).isEmpty();
		assertThat(this.calls).hasValue(0);
	}

	private OpenAiAppearanceExtractor extractor(String key) {
		OpenAiProperties properties = new OpenAiProperties();
		properties.setApiKey(key);
		properties.setBaseUrl("http://127.0.0.1:" + this.server.getAddress().getPort() + "/relay/v1");
		properties.setTimeout(Duration.ofMillis(700));
		return new OpenAiAppearanceExtractor(properties, this.jsonMapper);
	}

	private String completed(String text) {
		return this.jsonMapper.writeValueAsString(Map.of("status", "completed", "output",
				List.of(Map.of("type", "message", "content",
						List.of(Map.of("type", "output_text", "text", text))))));
	}

}
