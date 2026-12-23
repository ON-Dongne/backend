package com.ondongne.search.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.DensitySourceType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 배치 기반 {@code density_cell_visits} 저장소.
 * 세션 단위 재조정, 출처별 삭제, 서로 다른 참여자 수 집계를 담당한다.
 */
@Repository
public class DensityCellVisitRepository {

	private final JdbcTemplate jdbcTemplate;

	private final NamedParameterJdbcTemplate namedJdbcTemplate;

	public DensityCellVisitRepository(JdbcTemplate jdbcTemplate, NamedParameterJdbcTemplate namedJdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
		this.namedJdbcTemplate = namedJdbcTemplate;
	}

	/**
	 * 경보 단위 트랜잭션 권고 잠금을 획득해 파기와 갱신을 직렬화한다.
	 */
	public void acquireAlertLock(long alertId) {
		this.jdbcTemplate.query("SELECT pg_advisory_xact_lock(?)", (ps) -> ps.setLong(1, alertId), (rs) -> null);
	}

	/**
	 * 특정 세션의 현재 저장된 방문 {@code cell_hash} 집합을 조회한다.
	 */
	public Set<String> findCellHashesBySessionKey(long alertId, String sessionKey) {
		List<String> hashes = this.jdbcTemplate.queryForList(
				"SELECT cell_hash FROM density_cell_visits WHERE alert_id = ? AND session_key = ?", String.class,
				alertId, sessionKey);
		return trimAll(hashes);
	}

	/**
	 * 특정 세션의 방문 셀 가운데 주어진 {@code cell_hash}만 삭제한다.
	 */
	public void deleteVisits(long alertId, String sessionKey, Collection<String> cellHashes) {
		if (cellHashes == null || cellHashes.isEmpty()) {
			return;
		}
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("alertId", alertId)
			.addValue("sessionKey", sessionKey)
			.addValue("hashes", List.copyOf(cellHashes));
		this.namedJdbcTemplate.update("""
				DELETE FROM density_cell_visits
				WHERE alert_id = :alertId AND session_key = :sessionKey AND cell_hash IN (:hashes)
				""", params);
	}

	/**
	 * 특정 세션의 새 방문 셀 집합을 일괄 삽입한다.
	 */
	public void insertVisits(long alertId, String sessionKey, String participantKey, DensitySourceType sourceType,
			Collection<String> cellHashes, OffsetDateTime updatedAt) {
		if (cellHashes == null || cellHashes.isEmpty()) {
			return;
		}
		List<String> hashList = List.copyOf(cellHashes);
		OffsetDateTime kst = TimeConfig.toKst(updatedAt);
		String sql = """
				INSERT INTO density_cell_visits
				    (alert_id, cell_hash, session_key, participant_key, source_type, updated_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""";
		this.jdbcTemplate.batchUpdate(sql, hashList, hashList.size(), (ps, cellHash) -> {
			ps.setLong(1, alertId);
			ps.setString(2, cellHash);
			ps.setString(3, sessionKey);
			ps.setString(4, participantKey);
			ps.setString(5, sourceType.name());
			ps.setObject(6, kst, Types.TIMESTAMP_WITH_TIMEZONE);
		});
	}

	/**
	 * 특정 출처({@code REAL} 또는 {@code SYNTHETIC})의 방문 행을 삭제하고 영향 받은 {@code cell_hash} 집합을 돌려준다.
	 */
	public Set<String> deleteByAlertIdAndSourceType(long alertId, DensitySourceType sourceType) {
		List<String> deleted = this.jdbcTemplate.queryForList(
				"DELETE FROM density_cell_visits WHERE alert_id = ? AND source_type = ? RETURNING cell_hash",
				String.class, alertId, sourceType.name());
		return trimAll(deleted);
	}

	/**
	 * 주어진 셀들의 서로 다른 참여자 수({@code COUNT(DISTINCT participant_key)})를 집계한다.
	 */
	public Map<String, Integer> countDistinctParticipants(long alertId, Collection<String> cellHashes) {
		if (cellHashes == null || cellHashes.isEmpty()) {
			return Collections.emptyMap();
		}
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("alertId", alertId)
			.addValue("hashes", List.copyOf(cellHashes));
		String sql = """
				SELECT cell_hash, COUNT(DISTINCT participant_key) AS participant_count
				FROM density_cell_visits
				WHERE alert_id = :alertId AND cell_hash IN (:hashes)
				GROUP BY cell_hash
				""";
		Map<String, Integer> counts = new HashMap<>();
		this.namedJdbcTemplate.query(sql, params, (rs) -> {
			counts.put(rs.getString("cell_hash").trim(), rs.getInt("participant_count"));
		});
		return counts;
	}

	public int deleteAllByAlertId(long alertId) {
		return this.jdbcTemplate.update("DELETE FROM density_cell_visits WHERE alert_id = ?", alertId);
	}

	private static Set<String> trimAll(List<String> values) {
		Set<String> result = new HashSet<>(values.size());
		for (String value : values) {
			if (value != null) {
				result.add(value.trim());
			}
		}
		return result;
	}

}
