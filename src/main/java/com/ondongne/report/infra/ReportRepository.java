package com.ondongne.report.infra;

import java.util.List;

import com.ondongne.report.domain.Report;
import com.ondongne.report.domain.ReportStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 목격 제보 저장소.
 */
public interface ReportRepository extends JpaRepository<Report, Long> {

	List<Report> findByAlertIdOrderByCreatedAtDescIdDesc(long alertId);

	long countByAlertIdAndStatus(long alertId, ReportStatus status);

	long countByStatus(ReportStatus status);

	@Query("SELECT r.photoPath FROM Report r WHERE r.alertId = :alertId AND r.photoPath IS NOT NULL")
	List<String> findPhotoPathsByAlertId(@Param("alertId") long alertId);

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("DELETE FROM Report r WHERE r.alertId = :alertId")
	int deleteAllByAlertId(@Param("alertId") long alertId);

}
