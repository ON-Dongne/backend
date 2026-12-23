package com.ondongne.push.infra;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.domain.PushAlert;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 기반 {@code push_alerts} 저장소 (007 data-model.md 2장).
 */
@Repository
public class PushAlertRepository {

	private final JdbcTemplate jdbcTemplate;

	public PushAlertRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/** 처음 본 경보만 적는다. 이미 있으면 그대로 둔다. */
	public void saveFirstSeen(long alertId, boolean test, OffsetDateTime now) {
		this.jdbcTemplate.update("""
				INSERT INTO push_alerts (alert_id, is_test, first_seen_at) VALUES (?, ?, ?)
				ON CONFLICT (alert_id) DO NOTHING
				""", alertId, test, now);
	}

	public Map<Long, PushAlert> findAllById(List<Long> alertIds) {
		return this.jdbcTemplate
			.query("SELECT * FROM push_alerts WHERE alert_id = ANY (?)", (rs, rowNum) -> new PushAlert(
					rs.getLong("alert_id"), rs.getBoolean("is_test"),
					TimeConfig.toKst(rs.getObject("first_seen_at", OffsetDateTime.class)),
					TimeConfig.toKst(rs.getObject("targeted_at", OffsetDateTime.class)), rs.getInt("sent_count"),
					rs.getInt("failed_count"), rs.getInt("released_sent_count"), rs.getInt("released_failed_count")),
					(Object) alertIds.toArray(Long[]::new))
			.stream()
			.collect(Collectors.toMap(PushAlert::alertId, Function.identity()));
	}

	public Optional<PushAlert> findById(long alertId) {
		return Optional.ofNullable(findAllById(List.of(alertId)).get(alertId));
	}

	public void markTargeted(long alertId, OffsetDateTime now) {
		this.jdbcTemplate.update("UPDATE push_alerts SET targeted_at = ? WHERE alert_id = ? AND targeted_at IS NULL", now,
				alertId);
	}

	public void addSent(long alertId, boolean released) {
		this.jdbcTemplate.update(released
				? "UPDATE push_alerts SET released_sent_count = released_sent_count + 1 WHERE alert_id = ?"
				: "UPDATE push_alerts SET sent_count = sent_count + 1 WHERE alert_id = ?", alertId);
	}

	public void addFailed(long alertId, boolean released) {
		this.jdbcTemplate.update(released
				? "UPDATE push_alerts SET released_failed_count = released_failed_count + 1 WHERE alert_id = ?"
				: "UPDATE push_alerts SET failed_count = failed_count + 1 WHERE alert_id = ?", alertId);
	}

}
