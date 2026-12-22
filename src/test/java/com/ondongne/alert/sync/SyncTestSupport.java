package com.ondongne.alert.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

import com.ondongne.alert.sync.infra.SyncHttpClients;
import com.ondongne.support.PostgresTestBase;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 003 수집 테스트 기반 (tasks T015). Testcontainers PostgreSQL 위에서 돌고, 공공 출처는 {@link MockRestServiceServer}로 고정
 * 파일(src/test/resources/sync)을 돌려준다. 실제 공공 API는 부르지 않는다. 수색 기록은 002 테이블에 직접 넣는다. 모든 값은
 * 가상이다.
 */
public abstract class SyncTestSupport extends PostgresTestBase {

	protected static final String DISASTER_SMS_BASE = "http://disaster-sms.test";

	protected static final String SAFE182_BASE = "http://safe182.test";

	protected static final String KAKAO_LOCAL_BASE = "http://kakao-local.test";

	@Autowired
	protected JdbcTemplate jdbc;

	/** 고정 파일 내용. {@code name}은 {@code sync/} 아래 파일 이름이다. */
	protected static String fixture(String name) {
		try (InputStream in = SyncTestSupport.class.getResourceAsStream("/sync/" + name)) {
			if (in == null) {
				throw new IllegalArgumentException("고정 파일이 없다: " + name);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** 세 출처의 가짜 서버와, 그 서버에 묶인 {@link SyncHttpClients}. */
	protected static MockSources mockSources() {
		RestClient.Builder disaster = SyncHttpClients.configuredBuilder(Duration.ofSeconds(3), Duration.ofSeconds(10))
			.baseUrl(DISASTER_SMS_BASE);
		RestClient.Builder safe182 = SyncHttpClients.configuredBuilder(Duration.ofSeconds(3), Duration.ofSeconds(10))
			.baseUrl(SAFE182_BASE);
		RestClient.Builder kakao = SyncHttpClients.configuredBuilder(Duration.ofSeconds(3), Duration.ofSeconds(5))
			.baseUrl(KAKAO_LOCAL_BASE);
		MockRestServiceServer disasterServer = MockRestServiceServer.bindTo(disaster).build();
		MockRestServiceServer safe182Server = MockRestServiceServer.bindTo(safe182).build();
		MockRestServiceServer kakaoServer = MockRestServiceServer.bindTo(kakao).build();
		return new MockSources(new SyncHttpClients(disaster.build(), safe182.build(), kakao.build()), disasterServer,
				safe182Server, kakaoServer);
	}

	/** 다음 요청 하나에 고정 파일을 JSON으로 돌려준다. */
	protected static void respondFixture(MockRestServiceServer server, String fixtureName) {
		server.expect(anything()).andRespond(withSuccess(fixture(fixtureName), MediaType.APPLICATION_JSON));
	}

	/** 다음 요청 하나에 HTTP 오류로 답한다. */
	protected static void respondStatus(MockRestServiceServer server, HttpStatus status) {
		server.expect(anything()).andRespond(withStatus(status));
	}

	/**
	 * 진행 중 수색 세션과 받아들인 위치 하나를 넣는다(002 {@code search_sessions}, {@code track_points}). 사용자는 FK가 없어
	 * 가상 번호를 쓴다.
	 * @return 세션 번호
	 */
	protected long insertActiveSearch(long alertId, long userId) {
		Timestamp now = Timestamp.from(Instant.now());
		long sessionId = this.jdbc.queryForObject("""
				INSERT INTO search_sessions (alert_id, user_id, status, started_at, valid_point_count)
				VALUES (?, ?, 'ACTIVE', ?, 1)
				RETURNING session_id
				""", Long.class, alertId, userId, now);
		this.jdbc.update("""
				INSERT INTO track_points (session_id, client_seq, lat, lng, accuracy_m, recorded_at, filter_status,
				                          segment_no, created_at)
				VALUES (?, 1, 37.566000, 126.978000, 10.00, ?, 'ACCEPTED', 1, ?)
				""", sessionId, now, now);
		return sessionId;
	}

	protected int countTrackPoints(long sessionId) {
		return this.jdbc.queryForObject("SELECT count(*) FROM track_points WHERE session_id = ?", Integer.class,
				sessionId);
	}

	protected String searchStatus(long sessionId) {
		return this.jdbc.queryForObject("SELECT status FROM search_sessions WHERE session_id = ?", String.class,
				sessionId);
	}

	/** 가짜 출처 서버 묶음. */
	protected record MockSources(SyncHttpClients clients, MockRestServiceServer disasterSms,
			MockRestServiceServer safe182, MockRestServiceServer kakaoLocal) {

		public void verify() {
			this.disasterSms.verify();
			this.safe182.verify();
			this.kakaoLocal.verify();
		}

	}

}
