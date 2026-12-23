package com.ondongne.search.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.DensitySourceType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 기반 {@code road_footprint_visits} 저장소 (008 data-model.md 2장).
 * 부르는 쪽이 {@link DensityCellVisitRepository#acquireAlertLock}으로 경보 잠금을 먼저 잡는다.
 */
@Repository
public class RoadFootprintVisitRepository {

	private final JdbcTemplate jdbcTemplate;

	public RoadFootprintVisitRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * 수색 하나의 결과를 바꾼다. 저장된 것과 견주어 늘거나 빠진 것만 쓰고, 같으면 {@code false}를 돌려준다.
	 */
	public boolean replaceSession(long alertId, String sessionKey, String participantKey, DensitySourceType sourceType,
			String roadVersion, Collection<String> pieceIds, Collection<String> cellHashes, OffsetDateTime updatedAt) {
		Set<Unit> units = new HashSet<>();
		pieceIds.forEach((id) -> units.add(new Unit(UnitType.ROAD, id, roadVersion)));
		cellHashes.forEach((hash) -> units.add(new Unit(UnitType.CELL, hash, roadVersion)));

		Set<Unit> stored = new HashSet<>(this.jdbcTemplate.query(
				"SELECT unit_type, unit_key, road_version FROM road_footprint_visits WHERE alert_id = ? AND session_key = ?",
				(rs, rowNum) -> new Unit(UnitType.valueOf(rs.getString("unit_type")), rs.getString("unit_key"),
						rs.getString("road_version")),
				alertId, sessionKey));
		if (stored.equals(units)) {
			return false;
		}

		List<Unit> removed = stored.stream().filter((unit) -> !units.contains(unit)).toList();
		List<Unit> added = units.stream().filter((unit) -> !stored.contains(unit)).toList();
		delete(alertId, sessionKey, removed);
		insert(alertId, sessionKey, participantKey, sourceType, added, updatedAt);
		return true;
	}

	private void delete(long alertId, String sessionKey, List<Unit> units) {
		if (units.isEmpty()) {
			return;
		}
		String sql = "DELETE FROM road_footprint_visits WHERE alert_id = ? AND unit_type = ? AND unit_key = ? AND session_key = ?";
		this.jdbcTemplate.batchUpdate(sql, units, units.size(), (ps, unit) -> {
			ps.setLong(1, alertId);
			ps.setString(2, unit.type().name());
			ps.setString(3, unit.key());
			ps.setString(4, sessionKey);
		});
	}

	private void insert(long alertId, String sessionKey, String participantKey, DensitySourceType sourceType,
			List<Unit> units, OffsetDateTime updatedAt) {
		if (units.isEmpty()) {
			return;
		}
		OffsetDateTime kst = TimeConfig.toKst(updatedAt);
		String sql = """
				INSERT INTO road_footprint_visits
				    (alert_id, unit_type, unit_key, session_key, participant_key, source_type, road_version, updated_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?)
				""";
		this.jdbcTemplate.batchUpdate(sql, units, units.size(), (ps, unit) -> {
			ps.setLong(1, alertId);
			ps.setString(2, unit.type().name());
			ps.setString(3, unit.key());
			ps.setString(4, sessionKey);
			ps.setString(5, participantKey);
			ps.setString(6, sourceType.name());
			ps.setString(7, unit.roadVersion());
			ps.setObject(8, kst, Types.TIMESTAMP_WITH_TIMEZONE);
		});
	}

	/**
	 * 지금 쓰는 길 자료로 맞춘 행만 골라 단위마다 서로 다른 참여자 수를 센다.
	 */
	public ParticipantCounts countParticipants(long alertId, String roadVersion) {
		Map<String, Integer> roads = new TreeMap<>();
		Map<String, Integer> cells = new TreeMap<>();
		List<OffsetDateTime> updates = new ArrayList<>();
		this.jdbcTemplate.query("""
				SELECT unit_type, unit_key, COUNT(DISTINCT participant_key) AS participant_count,
				       MAX(updated_at) AS updated_at
				FROM road_footprint_visits
				WHERE alert_id = ? AND road_version = ?
				GROUP BY unit_type, unit_key
				""", (rs) -> {
			Map<String, Integer> target = (UnitType.valueOf(rs.getString("unit_type")) == UnitType.ROAD) ? roads : cells;
			target.put(rs.getString("unit_key"), rs.getInt("participant_count"));
			updates.add(TimeConfig.toKst(rs.getObject("updated_at", OffsetDateTime.class)));
		}, alertId, roadVersion);
		return new ParticipantCounts(roads, cells, updates.stream().max(Comparator.naturalOrder()).orElse(null));
	}

	/** 이 길 자료로 이미 계산한 수색. */
	public Set<String> findSessionKeys(long alertId, String roadVersion) {
		return new HashSet<>(this.jdbcTemplate.queryForList(
				"SELECT DISTINCT session_key FROM road_footprint_visits WHERE alert_id = ? AND road_version = ?",
				String.class, alertId, roadVersion));
	}

	public int deleteByAlertIdAndSourceType(long alertId, DensitySourceType sourceType) {
		return this.jdbcTemplate.update("DELETE FROM road_footprint_visits WHERE alert_id = ? AND source_type = ?",
				alertId, sourceType.name());
	}

	public int deleteAllByAlertId(long alertId) {
		return this.jdbcTemplate.update("DELETE FROM road_footprint_visits WHERE alert_id = ?", alertId);
	}

	/**
	 * @param roads 길 조각 id별 인원
	 * @param cells 길 밖 Geohash-8 칸별 인원
	 * @param updatedAt 마지막으로 바꿔 넣은 시각. 행이 없으면 {@code null}
	 */
	public record ParticipantCounts(Map<String, Integer> roads, Map<String, Integer> cells, OffsetDateTime updatedAt) {
	}

	private enum UnitType {

		ROAD, CELL

	}

	private record Unit(UnitType type, String key, String roadVersion) {
	}

}
