package com.ondongne.alert.support;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 통합 테스트는 DB 하나를 함께 쓴다. 테스트가 만든 경보를 지우고 처음에 진행 중이던 경보를 되돌려 다른 테스트에 영향을 주지 않게 한다.
 */
public final class AlertCleanup {

	private final JdbcTemplate jdbc;

	private final long lastAlertId;

	private final List<Long> activeIds;

	private final long lastReleaseId;

	private AlertCleanup(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
		this.lastAlertId = jdbc.queryForObject("SELECT coalesce(max(alert_id), 0) FROM alerts", Long.class);
		this.activeIds = jdbc.queryForList("SELECT alert_id FROM alerts WHERE status = 'ACTIVE'", Long.class);
		this.lastReleaseId = jdbc.queryForObject("SELECT coalesce(max(release_id), 0) FROM alert_releases",
				Long.class);
	}

	public static AlertCleanup remember(JdbcTemplate jdbc) {
		return new AlertCleanup(jdbc);
	}

	public void restore() {
		// 005 해제 기록은 경보를 참조하므로 먼저 지운다. 되돌린 진행 중 경보에 해제 기록이 남으면 다시 해제할 수 없다
		this.jdbc.update("DELETE FROM release_purge_steps WHERE release_id > ?", this.lastReleaseId);
		this.jdbc.update("DELETE FROM alert_releases WHERE release_id > ?", this.lastReleaseId);
		this.jdbc.update("DELETE FROM missing_persons WHERE alert_id > ?", this.lastAlertId);
		this.jdbc.update("DELETE FROM alerts WHERE alert_id > ?", this.lastAlertId);
		this.activeIds.forEach((id) -> this.jdbc
			.update("UPDATE alerts SET status = 'ACTIVE', released_at = NULL WHERE alert_id = ?", id));
	}

}
