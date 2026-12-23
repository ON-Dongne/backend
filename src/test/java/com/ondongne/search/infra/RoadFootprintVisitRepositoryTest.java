package com.ondongne.search.infra;

import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.DensitySourceType;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("길 조각별 발길 저장소")
class RoadFootprintVisitRepositoryTest extends PostgresTestBase {

	private static final long ALERT = 9_008_001L;

	private static final long OTHER_ALERT = 9_008_002L;

	private static final String V1 = "20260101-1";

	private static final String V2 = "20260101-2";

	private static final OffsetDateTime NOW = OffsetDateTime.now(TimeConfig.KST);

	@Autowired
	RoadFootprintVisitRepository repository;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@AfterEach
	void tearDown() {
		this.repository.deleteAllByAlertId(ALERT);
		this.repository.deleteAllByAlertId(OTHER_ALERT);
	}

	@Test
	@DisplayName("수색 하나의 결과를 통째로 바꾸고, 같은 결과면 쓰지 않는다")
	void replacesOneSessionAndSkipsWhenUnchanged() {
		assertThat(real(1, 10, V1, List.of("1-0", "1-1"), List.of("wydm6vkj"))).isTrue();
		assertThat(real(1, 10, V1, List.of("1-1", "1-0"), List.of("wydm6vkj"))).isFalse();
		assertThat(real(1, 10, V1, List.of("1-1", "1-2"), List.of())).isTrue();

		assertThat(this.repository.countParticipants(ALERT, V1).roads()).containsOnlyKeys("1-1", "1-2");
		assertThat(this.repository.countParticipants(ALERT, V1).cells()).isEmpty();

		// 조각은 같아도 길 자료가 바뀌면 다시 쓴다
		assertThat(real(1, 10, V2, List.of("1-1", "1-2"), List.of())).isTrue();
		assertThat(this.repository.countParticipants(ALERT, V1).roads()).isEmpty();
	}

	@Test
	@DisplayName("늘거나 빠진 것만 쓰고 그대로인 행은 건드리지 않는다")
	void writesOnlyWhatChanged() {
		real(1, 10, V1, List.of("1-0", "1-1"), List.of());
		String kept = rowVersion("1-1");

		assertThat(real(1, 10, V1, List.of("1-1", "1-2"), List.of("wydm6vkj"))).isTrue();

		assertThat(rowVersion("1-1")).isEqualTo(kept);
		assertThat(this.repository.countParticipants(ALERT, V1).roads()).containsOnlyKeys("1-1", "1-2");
	}

	@Test
	@DisplayName("같은 사람의 여러 수색은 한 명으로 세고, 다른 길 자료로 맞춘 행은 세지 않는다")
	void countsDistinctParticipantsOfCurrentVersion() {
		real(1, 10, V2, List.of("1-0"), List.of("wydm6vkj"));
		real(2, 10, V2, List.of("1-0"), List.of());
		real(3, 11, V2, List.of("1-0"), List.of());
		real(4, 12, V1, List.of("1-0"), List.of());
		synthetic(1, List.of("1-0", "1-1"));

		assertThat(this.repository.countParticipants(ALERT, V2).roads()).containsEntry("1-0", 3).containsEntry("1-1", 1);
		assertThat(this.repository.countParticipants(ALERT, V2).cells()).containsEntry("wydm6vkj", 1);
		assertThat(this.repository.countParticipants(OTHER_ALERT, V2).roads()).isEmpty();
	}

	@Test
	@DisplayName("합성 자료만 지우거나 경보 전체를 지운다")
	void deletesBySourceOrAlert() {
		real(1, 10, V2, List.of("1-0"), List.of());
		synthetic(1, List.of("1-0", "1-1"));

		assertThat(this.repository.deleteByAlertIdAndSourceType(ALERT, DensitySourceType.SYNTHETIC)).isEqualTo(2);
		assertThat(this.repository.countParticipants(ALERT, V2).roads()).containsOnlyKeys("1-0");
		assertThat(this.repository.deleteAllByAlertId(ALERT)).isEqualTo(1);
		assertThat(this.repository.deleteAllByAlertId(ALERT)).isZero();
	}

	@Test
	@DisplayName("칸 이름이나 키 접두가 틀리면 DB가 막는다")
	void databaseRejectsMalformedRows() {
		assertThatThrownBy(() -> real(1, 10, V1, List.of(), List.of("칸아님")))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.repository.replaceSession(ALERT, "S:1", "SYNTH:1", DensitySourceType.REAL, V1,
				List.of("1-0"), List.of(), NOW))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	/** 행을 다시 쓰면 바뀌는 PostgreSQL 내부 번호 */
	private String rowVersion(String pieceId) {
		return this.jdbcTemplate.queryForObject(
				"SELECT xmin::text || ctid::text FROM road_footprint_visits WHERE alert_id = ? AND unit_key = ?",
				String.class, ALERT, pieceId);
	}

	private boolean real(long session, long user, String version, List<String> pieces, List<String> cells) {
		return this.repository.replaceSession(ALERT, "S:" + session, "REAL:" + user, DensitySourceType.REAL, version,
				pieces, cells, NOW);
	}

	private void synthetic(long session, List<String> pieces) {
		this.repository.replaceSession(ALERT, "SYN:" + session, "SYNTH:" + session, DensitySourceType.SYNTHETIC, V2,
				pieces, List.of(), NOW);
	}

}
