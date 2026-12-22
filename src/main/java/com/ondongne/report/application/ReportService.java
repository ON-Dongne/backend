package com.ondongne.report.application;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.common.error.ErrorResponse;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import com.ondongne.report.api.dto.AdminReportListResponse;
import com.ondongne.report.api.dto.AdminReportListResponse.AdminReportItem;
import com.ondongne.report.api.dto.ReportCreateResponse;
import com.ondongne.report.api.dto.UpdateReportStatusResponse;
import com.ondongne.report.application.AdminMetricsQueryService.AdminMetrics;
import com.ondongne.report.domain.Report;
import com.ondongne.report.domain.ReportStatus;
import com.ondongne.report.infra.ReportPhotoStorage;
import com.ondongne.report.infra.ReportPhotoStorage.StoredPhoto;
import com.ondongne.report.infra.ReportRepository;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * 목격 제보 등록, 관리자 조회, 사진 열람, 상태 되돌리기 서비스 (F18, F20, Q3=A, 헌법 V).
 */
@Service
public class ReportService {

	private static final BigDecimal MIN_LAT = new BigDecimal("-90");

	private static final BigDecimal MAX_LAT = new BigDecimal("90");

	private static final BigDecimal MIN_LNG = new BigDecimal("-180");

	private static final BigDecimal MAX_LNG = new BigDecimal("180");

	private static final int MAX_MEMO_LENGTH = 1000;

	private final AlertQueryService alertQueryService;

	private final ReportRepository reportRepository;

	private final ReportPhotoStorage photoStorage;

	private final ReportPurgeService purgeService;

	private final AdminMetricsQueryService metricsQueryService;

	private final AlertRealtimePublisher realtimePublisher;

	private final JdbcTemplate jdbcTemplate;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public ReportService(AlertQueryService alertQueryService, ReportRepository reportRepository,
			ReportPhotoStorage photoStorage, ReportPurgeService purgeService,
			AdminMetricsQueryService metricsQueryService, AlertRealtimePublisher realtimePublisher,
			JdbcTemplate jdbcTemplate, TransactionTemplate transactionTemplate, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.reportRepository = reportRepository;
		this.photoStorage = photoStorage;
		this.purgeService = purgeService;
		this.metricsQueryService = metricsQueryService;
		this.realtimePublisher = realtimePublisher;
		this.jdbcTemplate = jdbcTemplate;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	public ReportCreateResponse createReport(long alertId, long reporterId, CreateReportCommand command) {
		String trimmedMemo = validateMemo(command.memo());
		validateCoordinates(command.lat(), command.lng());

		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			purgeIfOfficiallyReleased(alertId);
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}

		try {
			return this.transactionTemplate.execute((status) -> doCreateReport(alertId, reporterId, command.lat(),
					command.lng(), command.seenAt(), trimmedMemo, command.photo()));
		}
		catch (LateReleaseDetectedException ex) {
			purgeIfOfficiallyReleased(ex.alertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
	}

	private ReportCreateResponse doCreateReport(long alertId, long reporterId, BigDecimal lat, BigDecimal lng,
			OffsetDateTime seenAt, String trimmedMemo, MultipartFile photo) {
		acquireAlertLock(alertId);
		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			throw new LateReleaseDetectedException(alertId);
		}

		StoredPhoto stored = this.photoStorage.store(alertId, photo);
		try {
			OffsetDateTime now = nowKst();
			OffsetDateTime effectiveSeenAt = (seenAt != null) ? TimeConfig.toKst(seenAt) : now;
			Report report = Report.create(alertId, reporterId, lat, lng, effectiveSeenAt, trimmedMemo,
					(stored != null) ? stored.relativePath() : null,
					(stored != null) ? stored.contentType() : null, now);
			Report saved = this.reportRepository.saveAndFlush(report);
			AdminMetrics metrics = this.metricsQueryService.getMetrics(alertId);
			long scopedUnhandled = metrics.unhandledReports();
			this.realtimePublisher.publishReportUpdated(alertId, saved.getId(), "CREATED", saved.getStatus().name(),
					scopedUnhandled);
			this.realtimePublisher.publishKpiUpdated(alertId, metrics.activeSearchers(), scopedUnhandled);
			return new ReportCreateResponse(saved.getId(), saved.getAlertId(), TimeConfig.toKst(saved.getCreatedAt()));
		}
		catch (RuntimeException ex) {
			if (stored != null) {
				this.photoStorage.deleteQuietly(stored.relativePath());
			}
			throw ex;
		}
	}

	public AdminReportListResponse getAdminReports(long alertId) {
		if (!this.alertQueryService.isActive(alertId)) {
			purgeIfOfficiallyReleased(alertId);
			return new AdminReportListResponse(alertId, 0L, List.of());
		}
		List<Report> reports = this.reportRepository.findByAlertIdOrderByCreatedAtDescIdDesc(alertId);
		long unhandledCount = 0L;
		for (Report report : reports) {
			if (report.getStatus() == ReportStatus.UNHANDLED) {
				unhandledCount++;
			}
		}
		List<AdminReportItem> items = reports.stream().map(AdminReportItem::from).toList();
		return new AdminReportListResponse(alertId, unhandledCount, items);
	}

	public ReportPhoto getReportPhoto(long reportId) {
		Report report = this.reportRepository.findById(reportId)
			.orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
		if (!this.alertQueryService.isActive(report.getAlertId())) {
			purgeIfOfficiallyReleased(report.getAlertId());
			throw new BusinessException(ErrorCode.REPORT_NOT_FOUND);
		}
		if (report.getPhotoPath() == null || report.getPhotoContentType() == null) {
			throw new BusinessException(ErrorCode.REPORT_NOT_FOUND);
		}
		Optional<Path> pathOpt = this.photoStorage.find(report.getPhotoPath());
		Path path = pathOpt.orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
		return new ReportPhoto(path, MediaType.parseMediaType(report.getPhotoContentType()));
	}

	public UpdateReportStatusResponse updateStatus(long reportId, long adminUserId, ReportStatus newStatus) {
		Report existing = this.reportRepository.findById(reportId)
			.orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
		long alertId = existing.getAlertId();
		if (!this.alertQueryService.isActive(alertId)) {
			purgeIfOfficiallyReleased(alertId);
			throw new BusinessException(ErrorCode.REPORT_NOT_FOUND);
		}

		try {
			return this.transactionTemplate.execute((status) -> doUpdateStatus(reportId, alertId, adminUserId,
					newStatus));
		}
		catch (LateReleaseDetectedException ex) {
			purgeIfOfficiallyReleased(ex.alertId());
			throw new BusinessException(ErrorCode.REPORT_NOT_FOUND);
		}
	}

	private UpdateReportStatusResponse doUpdateStatus(long reportId, long alertId, long adminUserId,
			ReportStatus newStatus) {
		acquireAlertLock(alertId);
		if (!this.alertQueryService.isActive(alertId)) {
			throw new LateReleaseDetectedException(alertId);
		}
		Report report = this.reportRepository.findById(reportId)
			.orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
		report.changeStatus(newStatus, adminUserId, nowKst());
		this.reportRepository.flush();

		AdminMetrics metrics = this.metricsQueryService.getMetrics(alertId);
		long scopedUnhandled = metrics.unhandledReports();
		this.realtimePublisher.publishReportUpdated(alertId, report.getId(), "STATUS_CHANGED",
				report.getStatus().name(), scopedUnhandled);
		this.realtimePublisher.publishKpiUpdated(alertId, metrics.activeSearchers(), scopedUnhandled);
		return new UpdateReportStatusResponse(report.getId(), report.getAlertId(), report.getStatus().name(),
				report.getHandledBy(), TimeConfig.toKst(report.getHandledAt()), scopedUnhandled);
	}

	private void acquireAlertLock(long alertId) {
		this.jdbcTemplate.query("SELECT pg_advisory_xact_lock(?)", (ps) -> ps.setLong(1, alertId), (rs) -> null);
	}

	private void purgeIfOfficiallyReleased(long alertId) {
		if (this.alertQueryService.isReleased(alertId)) {
			this.purgeService.purgeByAlertId(alertId);
		}
	}

	private static String validateMemo(String memo) {
		if (memo == null || memo.isBlank()) {
			throw BusinessException.invalidField("memo", ErrorResponse.Reason.REQUIRED);
		}
		String trimmed = memo.trim();
		if (trimmed.length() > MAX_MEMO_LENGTH) {
			throw BusinessException.invalidField("memo", ErrorResponse.Reason.OUT_OF_RANGE);
		}
		return trimmed;
	}

	private static void validateCoordinates(BigDecimal lat, BigDecimal lng) {
		if (lat == null) {
			throw BusinessException.invalidField("lat", ErrorResponse.Reason.REQUIRED);
		}
		if (lat.compareTo(MIN_LAT) < 0 || lat.compareTo(MAX_LAT) > 0) {
			throw BusinessException.invalidField("lat", ErrorResponse.Reason.OUT_OF_RANGE);
		}
		if (lng == null) {
			throw BusinessException.invalidField("lng", ErrorResponse.Reason.REQUIRED);
		}
		if (lng.compareTo(MIN_LNG) < 0 || lng.compareTo(MAX_LNG) > 0) {
			throw BusinessException.invalidField("lng", ErrorResponse.Reason.OUT_OF_RANGE);
		}
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

	public record CreateReportCommand(BigDecimal lat, BigDecimal lng, OffsetDateTime seenAt, String memo,
			MultipartFile photo) {
	}

	public record ReportPhoto(Path path, MediaType mediaType) {
	}

	private static final class LateReleaseDetectedException extends RuntimeException {

		private final long alertId;

		private LateReleaseDetectedException(long alertId) {
			this.alertId = alertId;
		}

		private long alertId() {
			return this.alertId;
		}

	}

}
