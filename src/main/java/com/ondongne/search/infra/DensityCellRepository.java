package com.ondongne.search.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.DensityCell;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 배치 기반 {@code density_cells} 비식별 구체화 저장소.
 */
@Repository
public class DensityCellRepository {

	private final JdbcTemplate jdbcTemplate;

	private final NamedParameterJdbcTemplate namedJdbcTemplate;

	public DensityCellRepository(JdbcTemplate jdbcTemplate, NamedParameterJdbcTemplate namedJdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
		this.namedJdbcTemplate = namedJdbcTemplate;
	}

	public List<CellSnapshot> findAllByAlertId(long alertId) {
		String sql = """
				SELECT cell_hash, participant_count, level, updated_at
				FROM density_cells
				WHERE alert_id = ?
				ORDER BY cell_hash ASC
				""";
		return this.jdbcTemplate.query(sql,
				(rs, rowNum) -> new CellSnapshot(rs.getString("cell_hash").trim(), rs.getInt("participant_count"),
						rs.getShort("level"), TimeConfig.toKst(rs.getObject("updated_at", OffsetDateTime.class))),
				alertId);
	}

	/** 셀이 하나라도 있는 경보 번호. 해제됐거나 검증 전인지는 부르는 쪽이 가린다. */
	public List<Long> findAlertIds() {
		return this.jdbcTemplate.queryForList("SELECT DISTINCT alert_id FROM density_cells ORDER BY alert_id",
				Long.class);
	}

	public void applyCounts(long alertId, Collection<String> affectedHashes, Map<String, Integer> counts,
			OffsetDateTime updatedAt) {
		if (affectedHashes == null || affectedHashes.isEmpty()) {
			return;
		}
		List<String> zeroHashes = new ArrayList<>();
		List<UpsertRow> upserts = new ArrayList<>();
		OffsetDateTime kst = TimeConfig.toKst(updatedAt);

		for (String hash : affectedHashes) {
			int count = counts.getOrDefault(hash, 0);
			if (count <= 0) {
				zeroHashes.add(hash);
			}
			else {
				upserts.add(new UpsertRow(hash, count, DensityCell.levelFor(count)));
			}
		}

		if (!zeroHashes.isEmpty()) {
			MapSqlParameterSource params = new MapSqlParameterSource().addValue("alertId", alertId)
				.addValue("hashes", zeroHashes);
			this.namedJdbcTemplate.update(
					"DELETE FROM density_cells WHERE alert_id = :alertId AND cell_hash IN (:hashes)", params);
		}

		if (!upserts.isEmpty()) {
			String sql = """
					INSERT INTO density_cells (alert_id, cell_hash, participant_count, level, updated_at)
					VALUES (?, ?, ?, ?, ?)
					ON CONFLICT (alert_id, cell_hash) DO UPDATE
					SET participant_count = EXCLUDED.participant_count,
					    level = EXCLUDED.level,
					    updated_at = EXCLUDED.updated_at
					""";
			this.jdbcTemplate.batchUpdate(sql, upserts, upserts.size(), (ps, row) -> {
				ps.setLong(1, alertId);
				ps.setString(2, row.cellHash());
				ps.setInt(3, row.participantCount());
				ps.setShort(4, row.level());
				ps.setObject(5, kst, Types.TIMESTAMP_WITH_TIMEZONE);
			});
		}
	}

	public int deleteAllByAlertId(long alertId) {
		return this.jdbcTemplate.update("DELETE FROM density_cells WHERE alert_id = ?", alertId);
	}

	public record CellSnapshot(String cellHash, int participantCount, short level, OffsetDateTime updatedAt) {
	}

	private record UpsertRow(String cellHash, int participantCount, short level) {
	}

}
