package com.ondongne.push.infra;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.domain.PushDelivery;
import com.ondongne.push.domain.PushDelivery.Reached;
import com.ondongne.push.domain.PushDevice;
import com.ondongne.push.domain.PushKind;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 기반 {@code push_deliveries} 저장소 (007 data-model.md 3장). 결과를 적는 메서드는 {@code pending}이 보낸 것과 같을 때만
 * 고치고, 고쳤는지를 돌려준다. 보내는 사이에 휴대폰이 알림을 껐으면 고칠 행이 없다.
 */
@Repository
public class PushDeliveryRepository {

	private final JdbcTemplate jdbcTemplate;

	public PushDeliveryRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * 상자 안에 있고, 경보를 처음 보기 전에 켰고, 같은 사건의 경보로 아직 고르지 않은 휴대폰. 정확한 거리는 부른 쪽이 잰다.
	 * @param demoOnly 시연 휴대폰만 고를지
	 */
	public List<PushDevice> findCandidates(BigDecimal lat, BigDecimal lng, double latRange, double lngRange,
			boolean demoOnly, OffsetDateTime firstSeenAt, List<Long> incidentAlertIds) {
		return this.jdbcTemplate.query("""
				SELECT d.* FROM push_devices d
				WHERE d.region_lat BETWEEN ? AND ? AND d.region_lng BETWEEN ? AND ?
				  AND (d.demo_device OR NOT ?)
				  AND d.region_set_at <= ?
				  AND NOT EXISTS (SELECT 1 FROM push_deliveries p
				                  WHERE p.device_id = d.device_id AND p.alert_id = ANY (?))
				""", (rs, rowNum) -> PushDeviceRepository.map(rs), lat.doubleValue() - latRange,
				lat.doubleValue() + latRange, lng.doubleValue() - lngRange, lng.doubleValue() + lngRange, demoOnly,
				firstSeenAt, incidentAlertIds.toArray(Long[]::new));
	}

	/** 그 사이 알림을 끈 휴대폰이면 아무것도 넣지 않는다. */
	public void insertAlert(long deviceId, long alertId, String topic, boolean withPerson, OffsetDateTime now,
			OffsetDateTime giveUpAt) {
		this.jdbcTemplate.update("""
				INSERT INTO push_deliveries (device_id, alert_id, topic, with_person, pending, next_attempt_at, give_up_at)
				SELECT device_id, ?, ?, ?, 'ALERT', ?, ? FROM push_devices WHERE device_id = ?
				ON CONFLICT DO NOTHING
				""", alertId, topic, withPerson, now, giveUpAt, deviceId);
	}

	/** 아직 해제 알림을 넣지 않은 경보. */
	public List<Long> findAlertIdsNotReleased() {
		return this.jdbcTemplate.queryForList("""
				SELECT DISTINCT alert_id FROM push_deliveries WHERE pending IS DISTINCT FROM 'RELEASED' ORDER BY alert_id
				""", Long.class);
	}

	/** 실종자 정보를 담아 보냈고 숨긴 뒤의 문구를 아직 보내지 않은 경보. */
	public List<Long> findAlertIdsHideable() {
		return this.jdbcTemplate.queryForList("""
				SELECT DISTINCT alert_id FROM push_deliveries
				WHERE with_person AND NOT hidden_done AND reached <> 'NO' AND (pending IS NULL OR pending = 'ALERT')
				ORDER BY alert_id
				""", Long.class);
	}

	public List<Long> findAlertIdsWaiting() {
		return this.jdbcTemplate
			.queryForList("SELECT DISTINCT alert_id FROM push_deliveries WHERE pending = 'ALERT'", Long.class);
	}

	/**
	 * 해제된 경보의 기록을 해제 알림으로 바꾼다. 경보 알림을 받지 않은 휴대폰의 기록은 지우고, 한 휴대폰에 묶인 경보의 기록이 여럿이면
	 * 하나만 남긴다.
	 * @param alertIds 같은 사건의 해제된 경보
	 */
	public void markReleased(List<Long> alertIds, OffsetDateTime now, OffsetDateTime giveUpAt) {
		Long[] ids = alertIds.toArray(Long[]::new);
		this.jdbcTemplate.update("DELETE FROM push_deliveries WHERE alert_id = ANY (?) AND reached = 'NO'", (Object) ids);
		this.jdbcTemplate.update("""
				DELETE FROM push_deliveries p USING push_deliveries kept
				WHERE p.alert_id = ANY (?) AND kept.alert_id = ANY (?)
				  AND kept.device_id = p.device_id AND kept.alert_id < p.alert_id
				""", ids, ids);
		this.jdbcTemplate.update("""
				UPDATE push_deliveries SET pending = 'RELEASED', attempts = 0, next_attempt_at = ?, give_up_at = ?
				WHERE alert_id = ANY (?) AND pending IS DISTINCT FROM 'RELEASED'
				""", now, giveUpAt, ids);
	}

	/** 실종자 정보를 받은 휴대폰에 숨긴 뒤의 문구를 넣는다. */
	public void markHidden(long alertId, OffsetDateTime now, OffsetDateTime giveUpAt) {
		this.jdbcTemplate.update("""
				UPDATE push_deliveries SET pending = 'HIDDEN', attempts = 0, next_attempt_at = ?, give_up_at = ?
				WHERE alert_id = ? AND with_person AND NOT hidden_done AND reached <> 'NO'
				  AND (pending IS NULL OR pending = 'ALERT')
				""", now, giveUpAt, alertId);
	}

	/**
	 * 지금 보낼 것을 해제, 숨김, 경보 순서로 꺼낸다.
	 * @param joinableIds 지금 공개된 경보. 숨긴 경보의 {@code ALERT}는 꺼내지 않는다
	 */
	public List<PushDelivery> findDue(OffsetDateTime now, List<Long> joinableIds, int limit) {
		return this.jdbcTemplate.query("""
				SELECT d.*, p.alert_id, p.topic, p.with_person, p.reached, p.pending, p.attempts,
				       coalesce(a.is_test, FALSE) AS is_test
				FROM push_deliveries p
				JOIN push_devices d ON d.device_id = p.device_id
				LEFT JOIN push_alerts a ON a.alert_id = p.alert_id
				WHERE p.next_attempt_at <= ?
				  AND (p.pending IN ('RELEASED', 'HIDDEN') OR (p.pending = 'ALERT' AND p.alert_id = ANY (?)))
				ORDER BY CASE p.pending WHEN 'RELEASED' THEN 0 WHEN 'HIDDEN' THEN 1 ELSE 2 END,
				         p.next_attempt_at, p.device_id
				LIMIT ?
				""", (rs, rowNum) -> map(rs), now, joinableIds.toArray(Long[]::new), limit);
	}

	/**
	 * 그만둘 때가 지난 것. 해제와 숨김은 서버가 오래 꺼져 있었어도 한 번은 보내 본다.
	 */
	public List<PushDelivery> findExpired(OffsetDateTime now) {
		return this.jdbcTemplate.query("""
				SELECT d.*, p.alert_id, p.topic, p.with_person, p.reached, p.pending, p.attempts,
				       coalesce(a.is_test, FALSE) AS is_test
				FROM push_deliveries p
				JOIN push_devices d ON d.device_id = p.device_id
				LEFT JOIN push_alerts a ON a.alert_id = p.alert_id
				WHERE p.pending IS NOT NULL AND p.give_up_at <= ? AND (p.pending = 'ALERT' OR p.attempts > 0)
				""", (rs, rowNum) -> map(rs), now);
	}

	public void deleteExpiredReleases(OffsetDateTime now) {
		this.jdbcTemplate.update("DELETE FROM push_deliveries WHERE pending = 'RELEASED' AND give_up_at <= ?", now);
	}

	/** 전달 서비스가 받았다. 경보 알림이면 받은 것으로 적고, 숨긴 뒤의 문구면 끝냈다고 적는다. */
	public boolean finish(PushDelivery sent) {
		return this.jdbcTemplate.update("""
				UPDATE push_deliveries SET
				    reached = CASE WHEN pending = 'ALERT' THEN 'YES' ELSE reached END,
				    hidden_done = hidden_done OR pending = 'HIDDEN',
				    pending = NULL, attempts = 0, next_attempt_at = NULL, give_up_at = NULL
				WHERE device_id = ? AND alert_id = ? AND pending = ?
				""", sent.device().id(), sent.alertId(), sent.pending().name()) > 0;
	}

	/** 그만둔다. 받았을 수도 있는 휴대폰의 기록은 해제 알림을 위해 남긴다. */
	public boolean giveUp(PushDelivery delivery) {
		return this.jdbcTemplate.update("""
				UPDATE push_deliveries SET hidden_done = hidden_done OR pending = 'HIDDEN',
				    pending = NULL, attempts = 0, next_attempt_at = NULL, give_up_at = NULL
				WHERE device_id = ? AND alert_id = ? AND pending = ?
				""", delivery.device().id(), delivery.alertId(), delivery.pending().name()) > 0;
	}

	public boolean delete(PushDelivery delivery) {
		return this.jdbcTemplate.update("DELETE FROM push_deliveries WHERE device_id = ? AND alert_id = ? AND pending = ?",
				delivery.device().id(), delivery.alertId(), delivery.pending().name()) > 0;
	}

	/** @param maybeReached 응답을 못 받아 받았는지 모르는지 */
	public void retryAt(PushDelivery delivery, OffsetDateTime nextAttemptAt, boolean maybeReached) {
		this.jdbcTemplate.update("""
				UPDATE push_deliveries SET attempts = attempts + 1, next_attempt_at = ?,
				    reached = CASE WHEN ? AND pending = 'ALERT' AND reached = 'NO' THEN 'MAYBE' ELSE reached END
				WHERE device_id = ? AND alert_id = ? AND pending = ?
				""", nextAttemptAt, maybeReached, delivery.device().id(), delivery.alertId(), delivery.pending().name());
	}

	public int countWaiting(long alertId) {
		return this.jdbcTemplate.queryForObject(
				"SELECT count(*) FROM push_deliveries WHERE alert_id = ? AND pending = 'ALERT'", Integer.class, alertId);
	}

	private static PushDelivery map(ResultSet rs) throws SQLException {
		return new PushDelivery(PushDeviceRepository.map(rs), rs.getLong("alert_id"), rs.getString("topic"),
				rs.getBoolean("with_person"), Reached.valueOf(rs.getString("reached")),
				PushKind.valueOf(rs.getString("pending")), rs.getInt("attempts"), rs.getBoolean("is_test"));
	}

}
