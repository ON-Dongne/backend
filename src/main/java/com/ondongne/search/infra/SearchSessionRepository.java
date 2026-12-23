package com.ondongne.search.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.SearchSessionStatus;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 수색 세션 저장소.
 */
public interface SearchSessionRepository extends JpaRepository<SearchSession, Long> {

	Optional<SearchSession> findByUserIdAndStatus(Long userId, SearchSessionStatus status);

	List<SearchSession> findByUserIdOrderByStartedAtDesc(Long userId);

	List<SearchSession> findByStatus(SearchSessionStatus status);

	List<SearchSession> findByAlertIdAndStatusInOrderByIdAsc(Long alertId, Collection<SearchSessionStatus> statuses);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM SearchSession s WHERE s.id = :sessionId")
	Optional<SearchSession> findByIdForUpdate(@Param("sessionId") long sessionId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT s FROM SearchSession s WHERE s.alertId = :alertId ORDER BY s.id ASC")
	List<SearchSession> findAllByAlertIdOrderByIdAscForUpdate(@Param("alertId") long alertId);

}
