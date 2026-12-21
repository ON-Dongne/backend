package com.ondongne.search.infra;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.common.config.TimeConfig;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 배치 기반 {@code synthetic_track_points} 저장소.
 */
@Repository
public class SyntheticTrackPointRepository {

	private final JdbcTemplate jdbcTemplate;

	public SyntheticTrackPointRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	public void insertBatch(List<DraftSyntheticPoint> points) {
		if (points == null || points.isEmpty()) {
			return;
		}
		String sql = """
				INSERT INTO synthetic_track_points
				    (synthetic_session_id, seq, lat, lng, segment_no, recorded_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""";
		this.jdbcTemplate.batchUpdate(sql, points, 500, (ps, pt) -> {
			ps.setLong(1, pt.syntheticSessionId());
			ps.setInt(2, pt.seq());
			ps.setBigDecimal(3, BigDecimal.valueOf(pt.lat()).setScale(6, RoundingMode.HALF_UP));
			ps.setBigDecimal(4, BigDecimal.valueOf(pt.lng()).setScale(6, RoundingMode.HALF_UP));
			ps.setInt(5, pt.segmentNo());
			ps.setObject(6, TimeConfig.toKst(pt.recordedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
		});
	}

	public int deleteByAlertId(long alertId) {
		String sql = """
				DELETE FROM synthetic_track_points
				WHERE synthetic_session_id IN (
				    SELECT synthetic_session_id FROM synthetic_sessions WHERE alert_id = ?
				)
				""";
		return this.jdbcTemplate.update(sql, alertId);
	}

	public record DraftSyntheticPoint(long syntheticSessionId, int seq, double lat, double lng, int segmentNo,
			OffsetDateTime recordedAt) {
	}

}
