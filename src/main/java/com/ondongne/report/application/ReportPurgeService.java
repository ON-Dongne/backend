package com.ondongne.report.application;

import java.util.List;

import com.ondongne.report.infra.ReportPhotoStorage;
import com.ondongne.report.infra.ReportRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 경보 해제 시 목격 제보 DB 행과 첨부 사진 파일을 모두 영구 파기하는 서비스 (C4, T-7).
 * 여러 번 호출해도 오류 없이 0건 삭제로 처리되는 멱등 동작을 보장한다.
 */
@Service
public class ReportPurgeService {

	private static final Logger log = LoggerFactory.getLogger(ReportPurgeService.class);

	private final ReportRepository reportRepository;

	private final ReportPhotoStorage photoStorage;

	private final JdbcTemplate jdbcTemplate;

	public ReportPurgeService(ReportRepository reportRepository, ReportPhotoStorage photoStorage,
			JdbcTemplate jdbcTemplate) {
		this.reportRepository = reportRepository;
		this.photoStorage = photoStorage;
		this.jdbcTemplate = jdbcTemplate;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public ReportPurgeResult purgeByAlertId(long alertId) {
		this.jdbcTemplate.query("SELECT pg_advisory_xact_lock(?)", (ps) -> ps.setLong(1, alertId), (rs) -> null);
		List<String> photoPaths = this.reportRepository.findPhotoPathsByAlertId(alertId);
		int deletedReports = this.reportRepository.deleteAllByAlertId(alertId);
		int deletedFiles = this.photoStorage.deletePhotosAndAlertDir(alertId, photoPaths);
		if (deletedReports > 0 || deletedFiles > 0) {
			log.info("report purge alertId={} deletedReports={} deletedPhotoFiles={}", alertId, deletedReports,
					deletedFiles);
		}
		return new ReportPurgeResult(alertId, deletedReports, deletedFiles);
	}

	public record ReportPurgeResult(long alertId, int deletedReports, int deletedPhotoFiles) {
	}

}
