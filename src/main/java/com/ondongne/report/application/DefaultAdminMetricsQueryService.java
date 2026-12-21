package com.ondongne.report.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관제 연동 지표 기본 구현체.
 * 진행 중 수색 인원(ACTIVE 서로 다른 user_id)과 미처리 제보 수(UNHANDLED)를 집계한다.
 */
@Service
@Transactional(readOnly = true)
public class DefaultAdminMetricsQueryService implements AdminMetricsQueryService {

	private final AlertQueryService alertQueryService;

	private final JdbcTemplate jdbcTemplate;

	private final Clock clock;

	public DefaultAdminMetricsQueryService(AlertQueryService alertQueryService, JdbcTemplate jdbcTemplate,
			Clock clock) {
		this.alertQueryService = alertQueryService;
		this.jdbcTemplate = jdbcTemplate;
		this.clock = clock;
	}

	@Override
	public AdminMetrics getMetrics(Long alertId) {
		OffsetDateTime now = OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);

		if (alertId != null) {
			if (!this.alertQueryService.isActive(alertId)) {
				return new AdminMetrics(alertId, 0L, 0L, now);
			}
			long activeSearchers = queryLong(
					"SELECT COUNT(DISTINCT user_id) FROM search_sessions WHERE alert_id = ? AND status = 'ACTIVE'",
					alertId);
			long unhandledReports = queryLong(
					"SELECT COUNT(*) FROM reports WHERE alert_id = ? AND status = 'UNHANDLED'", alertId);
			return new AdminMetrics(alertId, activeSearchers, unhandledReports, now);
		}

		Map<Long, Boolean> activeCache = new HashMap<>();
		Set<Long> activeSearcherIds = new HashSet<>();
		this.jdbcTemplate.query("SELECT alert_id, user_id FROM search_sessions WHERE status = 'ACTIVE'", (rs) -> {
			long aId = rs.getLong("alert_id");
			if (isActiveCached(activeCache, aId)) {
				activeSearcherIds.add(rs.getLong("user_id"));
			}
		});

		long[] unhandledTotal = { 0L };
		this.jdbcTemplate.query(
				"SELECT alert_id, COUNT(*) AS cnt FROM reports WHERE status = 'UNHANDLED' GROUP BY alert_id", (rs) -> {
					long aId = rs.getLong("alert_id");
					if (isActiveCached(activeCache, aId)) {
						unhandledTotal[0] += rs.getLong("cnt");
					}
				});

		return new AdminMetrics(null, activeSearcherIds.size(), unhandledTotal[0], now);
	}

	private boolean isActiveCached(Map<Long, Boolean> cache, long alertId) {
		return cache.computeIfAbsent(alertId, this.alertQueryService::isActive);
	}

	private long queryLong(String sql, long alertId) {
		Long count = this.jdbcTemplate.queryForObject(sql, Long.class, alertId);
		return (count == null) ? 0L : count;
	}

}
