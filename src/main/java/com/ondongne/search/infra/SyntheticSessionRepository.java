package com.ondongne.search.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.ondongne.common.config.TimeConfig;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 기반 {@code synthetic_sessions} 저장소.
 */
@Repository
public class SyntheticSessionRepository {

	private final JdbcTemplate jdbcTemplate;

	public SyntheticSessionRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	public int findMaxParticipantNo(long alertId) {
		Integer max = this.jdbcTemplate.queryForObject(
				"SELECT COALESCE(MAX(participant_no), 0) FROM synthetic_sessions WHERE alert_id = ?", Integer.class,
				alertId);
		return (max == null) ? 0 : max;
	}

	public List<Long> insertBatch(long alertId, int startParticipantNo, int count, UUID batchId, long createdBy,
			OffsetDateTime createdAt) {
		OffsetDateTime kst = TimeConfig.toKst(createdAt);
		String sql = """
				INSERT INTO synthetic_sessions (alert_id, participant_no, batch_id, created_by, created_at)
				SELECT ?, s.participant_no, ?, ?, ?
				FROM generate_series(?, ?) AS s(participant_no)
				ORDER BY s.participant_no ASC
				RETURNING synthetic_session_id
				""";
		return this.jdbcTemplate.query(sql, (ps) -> {
			ps.setLong(1, alertId);
			ps.setObject(2, batchId);
			ps.setLong(3, createdBy);
			ps.setObject(4, kst, Types.TIMESTAMP_WITH_TIMEZONE);
			ps.setInt(5, startParticipantNo);
			ps.setInt(6, startParticipantNo + count - 1);
		}, (rs, rowNum) -> rs.getLong("synthetic_session_id"));
	}

	/** 합성 수색 번호마다 참여자 번호. */
	public Map<Long, Integer> findParticipantNos(long alertId) {
		Map<Long, Integer> found = new TreeMap<>();
		this.jdbcTemplate.query("SELECT synthetic_session_id, participant_no FROM synthetic_sessions WHERE alert_id = ?",
				(rs) -> {
					found.put(rs.getLong("synthetic_session_id"), rs.getInt("participant_no"));
				}, alertId);
		return found;
	}

	public int deleteByAlertId(long alertId) {
		return this.jdbcTemplate.update("DELETE FROM synthetic_sessions WHERE alert_id = ?", alertId);
	}

}
