package com.ondongne.alert.infra;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.PurgeStatus;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 해제 기록 저장소 (005 data-model.md {@code alert_releases}).
 */
public interface AlertReleaseRepository extends JpaRepository<AlertRelease, Long> {

	/**
	 * insert 전에 해제 번호를 받는다. 묶음 번호가 요청받은 경보의 해제 번호와 같아야 해서 미리 받는다.
	 */
	@Query(value = "select nextval(pg_get_serial_sequence('alert_releases', 'release_id'))", nativeQuery = true)
	long nextReleaseId();

	/** 경보 하나에 해제 기록은 한 건이다(FR-006). */
	Optional<AlertRelease> findByAlertId(Long alertId);

	/** 같은 묶음으로 함께 해제된 기록. 요청받은 경보가 먼저 오도록 번호 순이다. */
	List<AlertRelease> findByReleaseGroupIdOrderByIdAsc(Long releaseGroupId);

	List<AlertRelease> findByAlertIdIn(Collection<Long> alertIds);

	/**
	 * 다음 시도 시각이 지난 미완료 해제를 잠가 고른다. 다른 스케줄러나 다시 시도가 잡고 있는 행은 건너뛴다(research 2).
	 */
	@Query(value = """
			select * from alert_releases
			where purge_status <> 'COMPLETED' and next_attempt_at <= :now
			order by next_attempt_at, release_id
			limit :limit
			for update skip locked
			""", nativeQuery = true)
	List<AlertRelease> lockDue(@Param("now") OffsetDateTime now, @Param("limit") int limit);

	/**
	 * 해제 한 건을 잠가 읽는다. 이미 다른 Runner가 잡고 있으면 비어 있다(같은 해제를 두 곳에서 돌리지 않는다).
	 */
	@Query(value = "select * from alert_releases where release_id = :id for update skip locked", nativeQuery = true)
	Optional<AlertRelease> lockByIdSkipLocked(@Param("id") long releaseId);

	/** 해제 이력. 최근 순이고, 상태를 주면 그 상태만 준다(contracts/admin-release.md 3장). */
	@Query("""
			select r from AlertRelease r
			where (:status is null or r.purgeStatus = :status)
			order by r.releasedAt desc, r.id desc
			""")
	Page<AlertRelease> findHistory(@Param("status") PurgeStatus status, Pageable pageable);

}
