package com.ondongne.push.support;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.application.PushMessageComposer;
import com.ondongne.push.application.PushPlanner;
import com.ondongne.push.application.PushSender;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.infra.PushAlertRepository;
import com.ondongne.push.infra.PushDeliveryRepository;
import com.ondongne.push.infra.PushDeviceRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 알림 통합 시험 공통. 시각을 손으로 옮기고 전달 서비스는 가짜로 바꾼다. 이름과 주소는 모두 가상이다.
 */
public abstract class PushTestSupport extends PostgresTestBase {

	/** 가상 목격 지점. */
	protected static final double LAT = 37.5665;

	protected static final double LNG = 126.9780;

	/** 위도 1km. */
	protected static final double KM = 1 / 111.195;

	@Autowired
	protected JdbcTemplate jdbc;

	@Autowired
	protected AlertQueryService alertQueryService;

	@Autowired
	protected PushAlertRepository pushAlerts;

	@Autowired
	protected PushDeliveryRepository pushDeliveries;

	@Autowired
	protected PushDeviceRepository pushDevices;

	@Autowired
	protected PlatformTransactionManager transactionManager;

	protected final PushProperties properties = new PushProperties();

	protected final FakePushGateway gateway = new FakePushGateway();

	protected final MovableClock clock = new MovableClock();

	protected PushPlanner planner;

	protected PushSender sender;

	private AlertCleanup cleanup;

	private long lastIncidentId;

	@BeforeEach
	void setUpPush() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastIncidentId = this.jdbc.queryForObject("SELECT coalesce(max(incident_id), 0) FROM incidents",
				Long.class);
		// 시드처럼 이미 떠 있던 경보가 섞이지 않게 처리한 것으로 적어 둔다
		clearPush();
		this.jdbc.update("INSERT INTO push_alerts (alert_id, is_test, first_seen_at, targeted_at) "
				+ "SELECT alert_id, source = 'TEST', now(), now() FROM alerts");
		restart();
	}

	@AfterEach
	void tearDownPush() {
		clearPush();
		this.jdbc.update("UPDATE alerts SET incident_id = NULL WHERE incident_id > ?", this.lastIncidentId);
		this.jdbc.update("DELETE FROM incidents WHERE incident_id > ?", this.lastIncidentId);
		this.jdbc.update("DELETE FROM appearances WHERE person_id IN (SELECT person_id FROM missing_persons "
				+ "WHERE name_masked = '가○○알림')");
		this.cleanup.restore();
	}

	private void clearPush() {
		this.jdbc.update("DELETE FROM push_devices");
		this.jdbc.update("DELETE FROM push_alerts");
	}

	/** 서버를 새로 켠 것과 같다. DB에 남은 것만으로 이어서 한다. */
	protected void restart() {
		this.planner = new PushPlanner(this.alertQueryService, this.pushAlerts, this.pushDeliveries, this.properties,
				this.transactionManager, this.clock);
		this.sender = new PushSender(this.alertQueryService, this.pushDeliveries, this.pushAlerts, this.pushDevices,
				new PushMessageComposer(this.properties, JsonMapper.shared(), this.clock), this.gateway,
				this.transactionManager, this.clock);
	}

	/** 5초마다 하는 일을 한 번 한다. */
	protected void tick() {
		this.planner.planReleased();
		this.planner.planHidden();
		this.planner.planAlerts();
		this.sender.sendDue();
	}

	protected void tickAfter(Duration time) {
		this.clock.advance(time);
		tick();
	}

	/** 목격 지점에서 북쪽으로 {@code km} 떨어진 동을 고른 휴대폰. 지금보다 하루 전에 켰다. */
	protected String device(double km, int radiusKm) {
		return device("https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID(), km, radiusKm, false);
	}

	protected String device(String endpoint, double km, int radiusKm, boolean demo) {
		this.jdbc.update("""
				INSERT INTO push_devices (endpoint_hash, endpoint, p256dh, auth, region_code, region_name, region_lat,
				                          region_lng, radius_km, demo_device, region_set_at)
				VALUES (encode(sha256(convert_to(?, 'UTF8')), 'hex'), ?, 'key', 'auth', '1199910100', '서울 가상구 비밀동',
				        ?, ?, ?, ?, ?)
				""", endpoint, endpoint, LAT + km * KM, LNG, radiusKm, demo, now().minusDays(1));
		return endpoint;
	}

	/** 옷차림까지 정리된 공개 경보. */
	protected long alert(String source) {
		long alertId = pendingAlert(source, "EXACT");
		finishExtraction(alertId);
		return alertId;
	}

	/** 옷차림을 정리하는 중인 공개 경보. */
	protected long pendingAlert(String source, String precision) {
		String key = UUID.randomUUID().toString();
		boolean none = precision.equals("NONE");
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, msg_sn, safe182_id, visibility, coord_precision, miss_count,
				                    last_seen_in_source_at, expires_at)
				VALUES (?, FALSE, 'ACTIVE', '서울특별시 가상구', '가상공원 정문', ?, ?, '[가상] 원문', ?, ?, ?, 'PUBLIC', ?, 0,
				        ?, ?)
				RETURNING alert_id
				""", Long.class, source, none ? null : LAT, none ? null : LNG, Timestamp.from(Instant.now()),
				source.equals("DISASTER_SMS") ? key : null, source.equals("SAFE182") ? key : null, precision,
				Timestamp.from(Instant.now()), source.equals("TEST") ? null : now().plusDays(30));
		this.jdbc.update("INSERT INTO missing_persons (alert_id, name_masked, gender, age) VALUES (?, '가○○알림', 'M', 78)",
				alertId);
		this.jdbc.update("""
				INSERT INTO appearances (person_id, extract_status)
				SELECT person_id, 'PENDING' FROM missing_persons WHERE alert_id = ?
				""", alertId);
		return alertId;
	}

	protected void finishExtraction(long alertId) {
		this.jdbc.update("""
				UPDATE appearances SET extract_status = 'SUCCESS', top = '검정 반소매', bottom = '남색 반바지', extracted_at = ?
				WHERE person_id IN (SELECT person_id FROM missing_persons WHERE alert_id = ?)
				""", now(), alertId);
	}

	protected void visibility(long alertId, String visibility) {
		this.jdbc.update("UPDATE alerts SET visibility = ? WHERE alert_id = ?", visibility, alertId);
	}

	protected void link(long first, long second) {
		long incidentId = this.jdbc.queryForObject(
				"INSERT INTO incidents (linked_by, created_at) VALUES ('AUTO', now()) RETURNING incident_id", Long.class);
		this.jdbc.update("UPDATE alerts SET incident_id = ? WHERE alert_id IN (?, ?)", incidentId, first, second);
	}

	protected int count(String table) {
		return this.jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
	}

	protected OffsetDateTime now() {
		return OffsetDateTime.now(this.clock);
	}

	/** 손으로 옮기는 시계. 오늘 낮 12시(한국)에서 시작한다. */
	public static final class MovableClock extends Clock {

		private Instant now = LocalDate.now(TimeConfig.KST).atTime(12, 0).atZone(TimeConfig.KST).toInstant();

		public void advance(Duration time) {
			this.now = this.now.plus(time);
		}

		public void set(Instant time) {
			this.now = time;
		}

		@Override
		public Instant instant() {
			return this.now;
		}

		@Override
		public ZoneId getZone() {
			return TimeConfig.KST;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

	}

}
