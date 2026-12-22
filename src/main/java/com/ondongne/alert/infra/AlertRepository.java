package com.ondongne.alert.infra;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AlertVisibility;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 경보 저장소. 다른 도메인은 이 저장소를 직접 쓰지 않고 {@code AlertQueryService}를 거친다.
 */
public interface AlertRepository extends JpaRepository<Alert, Long> {

	/**
	 * 상태가 같은 경보를 최근 발령순으로, 실종자와 착의를 함께 읽는다. 실종자 행이 없어도 경보는 나온다.
	 */
	@Query("""
			select a from Alert a
			left join fetch a.missingPerson p
			left join fetch p.appearance
			where a.status = :status
			order by a.issuedAt desc, a.id desc
			""")
	List<Alert> findWithDetailsByStatus(@Param("status") AlertStatus status);

	/**
	 * 번호와 상태가 맞는 경보를 실종자와 착의까지 함께 읽는다. 실종자 행이 없어도 경보는 나온다.
	 */
	@Query("""
			select a from Alert a
			left join fetch a.missingPerson p
			left join fetch p.appearance
			where a.id = :id and a.status = :status
			""")
	Optional<Alert> findWithDetailsByIdAndStatus(@Param("id") Long id, @Param("status") AlertStatus status);

	/**
	 * 진행 중이고 visibility가 같은 경보를 최근 발령순으로, 실종자와 착의를 함께 읽는다. 시민 목록이 {@code PUBLIC}으로 부른다
	 * (contracts/alerts-delta.md 1절).
	 */
	@Query("""
			select a from Alert a
			left join fetch a.missingPerson p
			left join fetch p.appearance
			where a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE and a.visibility = :visibility
			order by a.issuedAt desc, a.id desc
			""")
	List<Alert> findActiveWithDetailsByVisibility(@Param("visibility") AlertVisibility visibility);

	/**
	 * 진행 중이고 visibility가 주어진 값 중 하나인 경보를 실종자와 착의까지 함께 읽는다. 시민 상세가 부른다
	 * (contracts/alerts-delta.md 2절).
	 */
	@Query("""
			select a from Alert a
			left join fetch a.missingPerson p
			left join fetch p.appearance
			where a.id = :id and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility in :visibilities
			""")
	Optional<Alert> findActiveWithDetailsByIdAndVisibilityIn(@Param("id") Long id,
			@Param("visibilities") Collection<AlertVisibility> visibilities);

	/** 사건에 묶인 진행 중 경보들의 출처. */
	@Query("""
			select a.source from Alert a
			where a.incidentId = :incidentId and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			""")
	List<AlertSource> findActiveSourcesByIncidentId(@Param("incidentId") Long incidentId);

	boolean existsByIdAndStatus(Long id, AlertStatus status);

	/** 긴급재난문자 일련번호로 찾는다(research 1-5). */
	Optional<Alert> findBySourceAndMsgSn(AlertSource source, String msgSn);

	/** 안전Dream 실종자 번호로 찾는다(research 1-5). */
	Optional<Alert> findBySourceAndSafe182Id(AlertSource source, String safe182Id);

	boolean existsByIdAndStatusAndVisibilityIn(Long id, AlertStatus status, Collection<AlertVisibility> visibilities);

	/**
	 * 출처 검증 때 그 출처의 진행 중 대기 경보 중 표시 기한이 지난 것을 {@code HIDDEN_EXPIRED}로 바꾼다(research 4절,
	 * data-model.md 3절). {@link #publishPending}보다 먼저 부른다.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_EXPIRED
			where a.source = :source and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility = com.ondongne.alert.domain.AlertVisibility.PENDING_REVIEW
			  and a.expiresAt is not null and a.expiresAt <= :now
			""")
	int hidePendingExpired(@Param("source") AlertSource source, @Param("now") OffsetDateTime now);

	/** 출처 검증 때 그 출처의 진행 중 대기 경보를 모두 {@code PUBLIC}으로 바꾼다(research 4절). */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.visibility = com.ondongne.alert.domain.AlertVisibility.PUBLIC
			where a.source = :source and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility = com.ondongne.alert.domain.AlertVisibility.PENDING_REVIEW
			""")
	int publishPending(@Param("source") AlertSource source);

	/** FR-006a: 진행 중인 시드 경보가 있는지. */
	boolean existsBySeedTrueAndStatus(AlertStatus status);


	/**
	 * 진행 중인 경보만 출처 확인 시각을 고친다(FR-020). 해제된 경보는 0을 돌려주고 아무것도 바꾸지 않는다. 경보 행 전체를 다시 쓰지
	 * 않아서 다른 기능이 같은 때 해제해도 되살아나지 않는다.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Alert a set a.lastSeenInSourceAt = :at
			where a.id = :id and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			""")
	int touchIfActive(@Param("id") Long id, @Param("at") OffsetDateTime at);

	/**
	 * 수집 때 좌표를 못 찾은({@code NONE}) 진행 중 경보에만 다음 수집에서 찾은 좌표를 채운다(003 T050). 이미 좌표가 있거나 해제된
	 * 경보는 0을 돌려주고 바꾸지 않는다. {@link #touchIfActive}처럼 필요한 칸만 고친다.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Alert a set a.lastSeenLat = :lat, a.lastSeenLng = :lng, a.coordPrecision = :precision
			where a.id = :id and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.coordPrecision = com.ondongne.alert.domain.CoordPrecision.NONE
			""")
	int fillCoordinatesIfNone(@Param("id") Long id, @Param("lat") java.math.BigDecimal lat,
			@Param("lng") java.math.BigDecimal lng,
			@Param("precision") com.ondongne.alert.domain.CoordPrecision precision);

	/**
	 * 대략 위치({@code REGION})인 진행 중 경보만 목격 장소로 찾은 좌표로 바꾼다(003 T061). 그 사이 해제됐거나 이미 다른 정밀도면 0을
	 * 돌려주고 바꾸지 않는다.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Alert a set a.lastSeenLat = :lat, a.lastSeenLng = :lng,
			       a.coordPrecision = com.ondongne.alert.domain.CoordPrecision.EXACT
			where a.id = :id and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.coordPrecision = com.ondongne.alert.domain.CoordPrecision.REGION
			""")
	int refineRegionToExact(@Param("id") Long id, @Param("lat") java.math.BigDecimal lat,
			@Param("lng") java.math.BigDecimal lng);

	/**
	 * 안전Dream 정상 조회에서 다시 확인한, 표시 기한 전 진행 중 경보의 누락 횟수를 0으로 돌리고 {@code HIDDEN_MISSING}이면
	 * {@code PUBLIC}으로 되돌린다(FR-018).
	 * @param ids 이번 응답의 실종자 번호. 비어 있으면 안 된다
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.missCount = 0,
			       a.visibility = case when a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_MISSING
			                           then com.ondongne.alert.domain.AlertVisibility.PUBLIC else a.visibility end
			where a.source = com.ondongne.alert.domain.AlertSource.SAFE182
			  and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.expiresAt is not null and a.expiresAt > :now
			  and a.safe182Id in :ids
			""")
	int resetSeenSafe182(@Param("ids") Collection<String> ids, @Param("now") OffsetDateTime now);

	/**
	 * 표시 기한이 지난 {@code HIDDEN_MISSING} 안전Dream 경보가 다시 나와도 {@code PUBLIC}이 아니라 {@code HIDDEN_EXPIRED}로
	 * 둔다(data-model.md 3절).
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_EXPIRED
			where a.source = com.ondongne.alert.domain.AlertSource.SAFE182
			  and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_MISSING
			  and a.expiresAt is not null and a.expiresAt <= :now
			  and a.safe182Id in :ids
			""")
	int expireSeenHiddenSafe182(@Param("ids") Collection<String> ids, @Param("now") OffsetDateTime now);

	/**
	 * 이번 응답에 없는, 표시 기한 전 진행 중 안전Dream 경보의 누락 횟수를 1 올린다(research 3-4).
	 * @param ids 이번 응답의 실종자 번호. 비어 있으면 안 된다
	 * @return 올린 건수({@code sync_calls.missed_count})
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.missCount = a.missCount + 1
			where a.source = com.ondongne.alert.domain.AlertSource.SAFE182
			  and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.expiresAt is not null and a.expiresAt > :now
			  and a.safe182Id not in :ids
			""")
	int countMissedSafe182(@Param("ids") Collection<String> ids, @Param("now") OffsetDateTime now);

	/**
	 * 누락이 {@code threshold}회 이상인 진행 중 {@code PUBLIC} 안전Dream 경보를 {@code HIDDEN_MISSING}으로 바꾼다. 검증 전
	 * 경보는 숨김으로 바꾸지 않는다(FR-018).
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_MISSING
			where a.source = com.ondongne.alert.domain.AlertSource.SAFE182
			  and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility = com.ondongne.alert.domain.AlertVisibility.PUBLIC
			  and a.missCount >= :threshold
			""")
	int hideMissingSafe182(@Param("threshold") int threshold);

	/**
	 * 표시 기한이 지난 진행 중 {@code PUBLIC}·{@code HIDDEN_MISSING} 경보를 {@code HIDDEN_EXPIRED}로 바꾼다(FR-016·018).
	 * {@code PENDING_REVIEW}는 출처 검증 때 따로 바뀌고({@link #hidePendingExpired}), TEST는 기한이 없어 빠진다.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Alert a set a.visibility = com.ondongne.alert.domain.AlertVisibility.HIDDEN_EXPIRED
			where a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.visibility in (com.ondongne.alert.domain.AlertVisibility.PUBLIC,
			                       com.ondongne.alert.domain.AlertVisibility.HIDDEN_MISSING)
			  and a.expiresAt is not null and a.expiresAt <= :now
			""")
	int hideExpired(@Param("now") OffsetDateTime now);

	/** 사건에 묶인 출처별 경보. 묶인 경보의 대표(안전Dream)를 찾을 때 쓴다(FR-018). */
	Optional<Alert> findFirstByIncidentIdAndSourceAndStatus(Long incidentId, AlertSource source, AlertStatus status);

	/** 사건에 묶인 경보 전부(상태와 상관없이). 연결을 풀 때 쓴다. */
	List<Alert> findByIncidentId(Long incidentId);

	/**
	 * 자동 연결 후보: 다른 출처의 진행 중이고 아직 단독인 수집 경보 중 가린 이름·성별·나이가 같은 것(FR-019). 실종 날짜와 시군구는
	 * 서비스가 비교한다.
	 */
	@Query("""
			select a from Alert a
			join fetch a.missingPerson p
			where a.source = :source and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			  and a.incidentId is null
			  and p.nameMasked = :nameMasked and p.gender = :gender and p.age = :age
			""")
	List<Alert> findLinkCandidates(@Param("source") AlertSource source, @Param("nameMasked") String nameMasked,
			@Param("gender") com.ondongne.alert.domain.Gender gender, @Param("age") Integer age);

	/** 주어진 사건 중 진행 중 안전Dream 경보가 있는 사건 번호. 시민 목록에서 대표를 고를 때 쓴다(research 3-5). */
	@Query("""
			select distinct a.incidentId from Alert a
			where a.incidentId in :incidentIds and a.source = com.ondongne.alert.domain.AlertSource.SAFE182
			  and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			""")
	List<Long> findIncidentIdsWithActiveSafe182(@Param("incidentIds") Collection<Long> incidentIds);

	/**
	 * 경보 한 건을 {@code FOR UPDATE}로 읽는다. 005 해제 확정과 001 착의 추출 결과 저장이 같은 행을 잡아 직렬화된다
	 * (005 contracts/domain-calls.md 3장, research 5).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from Alert a where a.id = :id")
	Optional<Alert> findByIdForUpdate(@Param("id") Long id);

	/**
	 * 같은 사건에 묶인 진행 중 경보를 {@code FOR UPDATE}로 번호 순에 읽는다. 005 해제가 묶인 경보를 함께 해제할 때 쓴다
	 * (005 contracts/domain-calls.md 3장, research 1).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select a from Alert a
			where a.incidentId = :incidentId and a.status = com.ondongne.alert.domain.AlertStatus.ACTIVE
			order by a.id
			""")
	List<Alert> findActiveByIncidentIdForUpdate(@Param("incidentId") Long incidentId);

}
