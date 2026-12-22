package com.ondongne.alert.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AlertVisibility;

import org.springframework.data.jpa.repository.JpaRepository;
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

	/** FR-006a: 진행 중인 시드 경보가 있는지. */
	boolean existsBySeedTrueAndStatus(AlertStatus status);

}
