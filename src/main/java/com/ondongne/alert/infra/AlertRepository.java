package com.ondongne.alert.infra;

import java.util.List;
import java.util.Optional;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;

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

	boolean existsByIdAndStatus(Long id, AlertStatus status);

	/** FR-006a: 진행 중인 시드 경보가 있는지. */
	boolean existsBySeedTrueAndStatus(AlertStatus status);

}
