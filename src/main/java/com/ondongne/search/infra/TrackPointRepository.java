package com.ondongne.search.infra;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.TrackEvaluator.EvaluatedPoint;
import com.ondongne.search.domain.TrackEvaluator.RawPoint;
import com.ondongne.search.domain.TrackFilterStatus;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 배치 기반 이동 경로 지점 저장소. {@code ON CONFLICT DO NOTHING}과 대량 판정 갱신 시 JPA 1차 캐시
 * 불일치를 방지한다.
 */
@Repository
public class TrackPointRepository {

	private static final BigDecimal MAX_STORED_ACCURACY_M = new BigDecimal("9999.99");

	private final JdbcTemplate jdbcTemplate;

	private final NamedParameterJdbcTemplate namedJdbcTemplate;

	public TrackPointRepository(JdbcTemplate jdbcTemplate, NamedParameterJdbcTemplate namedJdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
		this.namedJdbcTemplate = namedJdbcTemplate;
	}

	public Set<Integer> findExistingClientSeqs(long sessionId, Collection<Integer> clientSeqs) {
		if (clientSeqs == null || clientSeqs.isEmpty()) {
			return Collections.emptySet();
		}
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("sessionId", sessionId)
			.addValue("seqs", List.copyOf(clientSeqs));
		List<Integer> existing = this.namedJdbcTemplate.queryForList(
				"SELECT client_seq FROM track_points WHERE session_id = :sessionId AND client_seq IN (:seqs)", params,
				Integer.class);
		return new HashSet<>(existing);
	}

	/**
	 * 신규 위치 점들을 멱등 삽입한다. 이미 같은 {@code (session_id, client_seq)}가 있으면 건너뛴다.
	 */
	public void insertIgnoreDuplicates(long sessionId, List<DraftPoint> drafts, OffsetDateTime createdAt) {
		if (drafts.isEmpty()) {
			return;
		}
		String sql = """
				INSERT INTO track_points
				    (session_id, client_seq, lat, lng, accuracy_m, recorded_at, filter_status, segment_no, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (session_id, client_seq) DO NOTHING
				""";
		this.jdbcTemplate.batchUpdate(sql, drafts, drafts.size(), (ps, draft) -> {
			ps.setLong(1, sessionId);
			ps.setInt(2, draft.clientSeq());
			ps.setBigDecimal(3, BigDecimal.valueOf(draft.lat()).setScale(6, RoundingMode.HALF_UP));
			ps.setBigDecimal(4, BigDecimal.valueOf(draft.lng()).setScale(6, RoundingMode.HALF_UP));
			ps.setBigDecimal(5, clampedAccuracy(draft.accuracyM()));
			ps.setObject(6, TimeConfig.toKst(draft.recordedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
			ps.setString(7, TrackFilterStatus.REJECTED_ACCURACY.name());
			ps.setNull(8, Types.INTEGER);
			ps.setObject(9, TimeConfig.toKst(createdAt), Types.TIMESTAMP_WITH_TIMEZONE);
		});
	}

	public List<RawPoint> findAllOrderedBySession(long sessionId) {
		String sql = """
				SELECT point_id, client_seq, lat, lng, accuracy_m, recorded_at
				FROM track_points
				WHERE session_id = ?
				ORDER BY recorded_at ASC, client_seq ASC
				""";
		return this.jdbcTemplate.query(sql,
				(rs, rowNum) -> new RawPoint(rs.getLong("point_id"), rs.getInt("client_seq"), rs.getDouble("lat"),
						rs.getDouble("lng"), rs.getDouble("accuracy_m"),
						TimeConfig.toKst(rs.getObject("recorded_at", OffsetDateTime.class))),
				sessionId);
	}

	/** 저장된 판정을 함께 읽는다. 새 판정과 비교해 달라진 점만 다시 저장하는 데 쓴다. */
	public List<StoredPoint> findAllStoredBySession(long sessionId) {
		String sql = """
				SELECT point_id, client_seq, lat, lng, accuracy_m, recorded_at, filter_status, segment_no
				FROM track_points
				WHERE session_id = ?
				ORDER BY recorded_at ASC, client_seq ASC
				""";
		return this.jdbcTemplate.query(sql,
				(rs, rowNum) -> new StoredPoint(
						new RawPoint(rs.getLong("point_id"), rs.getInt("client_seq"), rs.getDouble("lat"),
								rs.getDouble("lng"), rs.getDouble("accuracy_m"),
								TimeConfig.toKst(rs.getObject("recorded_at", OffsetDateTime.class))),
						TrackFilterStatus.valueOf(rs.getString("filter_status")),
						rs.getObject("segment_no", Integer.class)),
				sessionId);
	}

	public void updateEvaluations(List<EvaluatedPoint> evaluated) {
		if (evaluated.isEmpty()) {
			return;
		}
		String sql = "UPDATE track_points SET filter_status = ?, segment_no = ? WHERE point_id = ?";
		this.jdbcTemplate.batchUpdate(sql, evaluated, evaluated.size(), (ps, point) -> {
			ps.setString(1, point.filterStatus().name());
			if (point.segmentNo() == null) {
				ps.setNull(2, Types.INTEGER);
			}
			else {
				ps.setInt(2, point.segmentNo());
			}
			ps.setLong(3, point.pointId());
		});
	}

	public int deleteBySessionIds(List<Long> sessionIds) {
		if (sessionIds == null || sessionIds.isEmpty()) {
			return 0;
		}
		MapSqlParameterSource params = new MapSqlParameterSource("sessionIds", sessionIds);
		return this.namedJdbcTemplate.update("DELETE FROM track_points WHERE session_id IN (:sessionIds)", params);
	}

	private static BigDecimal clampedAccuracy(double accuracyM) {
		BigDecimal scaled = BigDecimal.valueOf(accuracyM).setScale(2, RoundingMode.HALF_UP);
		return (scaled.compareTo(MAX_STORED_ACCURACY_M) > 0) ? MAX_STORED_ACCURACY_M : scaled;
	}

	public record StoredPoint(RawPoint point, TrackFilterStatus filterStatus, Integer segmentNo) {

		public boolean differsFrom(EvaluatedPoint evaluated) {
			return this.filterStatus != evaluated.filterStatus()
					|| !Objects.equals(this.segmentNo, evaluated.segmentNo());
		}

	}

	public record DraftPoint(int clientSeq, double lat, double lng, double accuracyM, OffsetDateTime recordedAt) {
	}

}
