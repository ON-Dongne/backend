package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.domain.DensitySourceType;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.infra.DensityCellVisitRepository;
import com.ondongne.search.infra.SyntheticSessionRepository;
import com.ondongne.search.infra.SyntheticTrackPointRepository;
import com.ondongne.search.infra.SyntheticTrackPointRepository.DraftSyntheticPoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST 경보 전용 시연/부하 측정용 합성 참여자 경로 투입 및 삭제 서비스 (C8, T-6).
 * 로그와 응답에는 좌표나 식별 정보를 남기지 않고 집계 건수와 소요 시간만 기록한다.
 */
@Service
public class SyntheticTrackService {

	private static final Logger log = LoggerFactory.getLogger(SyntheticTrackService.class);

	private static final double DEFAULT_CENTER_LAT = 37.5006;

	private static final double DEFAULT_CENTER_LNG = 127.0364;

	private static final int DEFAULT_POINTS_PER_PARTICIPANT = 20;

	private static final int DEFAULT_RADIUS_M = 300;

	private static final double METERS_PER_LAT_DEG = 111_320.0;

	/** 합성 위치의 정확도 값 (008 contracts/road-matching.md 1장). */
	private static final double SYNTHETIC_ACCURACY_M = 5.0;

	private final AlertQueryService alertQueryService;

	private final DensityCellVisitRepository visitRepository;

	private final SyntheticSessionRepository syntheticSessionRepository;

	private final SyntheticTrackPointRepository syntheticTrackPointRepository;

	private final DensityRefreshService densityRefreshService;

	private final SearchDensityPurgeService purgeService;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public SyntheticTrackService(AlertQueryService alertQueryService, DensityCellVisitRepository visitRepository,
			SyntheticSessionRepository syntheticSessionRepository,
			SyntheticTrackPointRepository syntheticTrackPointRepository, DensityRefreshService densityRefreshService,
			SearchDensityPurgeService purgeService, TransactionTemplate transactionTemplate, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.visitRepository = visitRepository;
		this.syntheticSessionRepository = syntheticSessionRepository;
		this.syntheticTrackPointRepository = syntheticTrackPointRepository;
		this.densityRefreshService = densityRefreshService;
		this.purgeService = purgeService;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	public InjectResult inject(long alertId, long adminUserId, InjectCommand command) {
		Optional<AlertSource> precheckSource = this.alertQueryService.findActiveSource(alertId);
		if (precheckSource.isEmpty()) {
			purgeIfOfficiallyReleased(alertId);
			throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
		}
		if (precheckSource.get() != AlertSource.TEST) {
			throw new BusinessException(ErrorCode.SYNTHETIC_NOT_ALLOWED_FOR_REAL_ALERT);
		}

		try {
			return this.transactionTemplate.execute((status) -> doInject(alertId, adminUserId, command));
		}
		catch (LateReleaseDetectedException ex) {
			purgeIfOfficiallyReleased(ex.alertId());
			throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
		}
	}

	private InjectResult doInject(long alertId, long adminUserId, InjectCommand command) {
		this.visitRepository.acquireAlertLock(alertId);

		Optional<AlertSource> sourceOpt = this.alertQueryService.findActiveSource(alertId);
		if (sourceOpt.isEmpty()) {
			throw new LateReleaseDetectedException(alertId);
		}
		if (sourceOpt.get() != AlertSource.TEST) {
			throw new BusinessException(ErrorCode.SYNTHETIC_NOT_ALLOWED_FOR_REAL_ALERT);
		}

		long startedNs = System.nanoTime();
		int participantCount = command.participantCount();
		int pointsPerParticipant = (command.pointsPerParticipant() != null) ? command.pointsPerParticipant()
				: DEFAULT_POINTS_PER_PARTICIPANT;
		double centerLat = (command.centerLat() != null) ? command.centerLat() : DEFAULT_CENTER_LAT;
		double centerLng = (command.centerLng() != null) ? command.centerLng() : DEFAULT_CENTER_LNG;
		int radiusM = (command.radiusM() != null) ? command.radiusM() : DEFAULT_RADIUS_M;
		long seed = (command.seed() != null) ? command.seed() : 42L;

		double metersPerLngDeg = METERS_PER_LAT_DEG * Math.cos(Math.toRadians(centerLat));
		UUID batchId = UUID.randomUUID();
		OffsetDateTime now = nowKst();
		int startParticipantNo = this.syntheticSessionRepository.findMaxParticipantNo(alertId) + 1;
		List<Long> sessionIds = this.syntheticSessionRepository.insertBatch(alertId, startParticipantNo,
				participantCount, batchId, adminUserId, now);

		Random random = new Random(seed);
		List<DraftSyntheticPoint> allDrafts = new ArrayList<>(participantCount * pointsPerParticipant);
		List<List<AcceptedSegmentPoint>> allParticipantPoints = new ArrayList<>(participantCount);

		for (int i = 0; i < sessionIds.size(); i++) {
			long sessionId = sessionIds.get(i);
			List<AcceptedSegmentPoint> track = generateTrack(i, pointsPerParticipant, centerLat, centerLng, radiusM,
					metersPerLngDeg, random, now);
			allParticipantPoints.add(track);
			for (int seq = 0; seq < track.size(); seq++) {
				AcceptedSegmentPoint pt = track.get(seq);
				allDrafts.add(new DraftSyntheticPoint(sessionId, seq + 1, pt.lat(), pt.lng(), 1, pt.recordedAt()));
			}
		}

		this.syntheticTrackPointRepository.insertBatch(allDrafts);

		Set<String> touchedCells = new java.util.HashSet<>();
		for (int i = 0; i < sessionIds.size(); i++) {
			long sessionId = sessionIds.get(i);
			int participantNo = startParticipantNo + i;
			DensityRefreshService.RefreshResult refresh = this.densityRefreshService.reconcileSyntheticSession(alertId,
					sessionId, participantNo, List.of(allParticipantPoints.get(i)));
			if (refresh.skippedDueToInactive()) {
				throw new LateReleaseDetectedException(alertId);
			}
			touchedCells.addAll(com.ondongne.search.domain.Geohash.collectVisitedCells(List.of(allParticipantPoints.get(i))));
		}

		long elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L;
		log.info("synthetic inject alertId={} batchId={} participants={} points={} cells={} elapsedMs={}", alertId,
				batchId, participantCount, allDrafts.size(), touchedCells.size(), elapsedMs);
		return new InjectResult(alertId, batchId, participantCount, allDrafts.size(), touchedCells.size(), elapsedMs);
	}

	public DeleteResult deleteAll(long alertId) {
		return this.transactionTemplate.execute((status) -> doDeleteAll(alertId));
	}

	private DeleteResult doDeleteAll(long alertId) {
		this.visitRepository.acquireAlertLock(alertId);
		int deletedPoints = this.syntheticTrackPointRepository.deleteByAlertId(alertId);
		int deletedSessions = this.syntheticSessionRepository.deleteByAlertId(alertId);
		Set<String> affectedCells = this.visitRepository.deleteByAlertIdAndSourceType(alertId,
				DensitySourceType.SYNTHETIC);
		this.densityRefreshService.recalculateAffectedCells(alertId, affectedCells);
		log.info("synthetic delete alertId={} sessions={} points={} recalculatedCells={}", alertId, deletedSessions,
				deletedPoints, affectedCells.size());
		return new DeleteResult(alertId, deletedSessions, deletedPoints, affectedCells.size());
	}

	private void purgeIfOfficiallyReleased(long alertId) {
		if (this.alertQueryService.isReleased(alertId)) {
			this.purgeService.purgeByAlertId(alertId);
		}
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

	private static List<AcceptedSegmentPoint> generateTrack(int participantIdx, int pointsPerParticipant,
			double centerLat, double centerLng, int radiusM, double metersPerLngDeg, Random random,
			OffsetDateTime baseTime) {
		List<AcceptedSegmentPoint> points = new ArrayList<>(pointsPerParticipant);
		// 중앙 보행로에 다수가 겹치고 외곽으로 갈라지게 하여 1~3단계를 모두 재현한다.
		double baseAngle = (participantIdx % 12) * (Math.PI / 6.0) + (random.nextDouble() - 0.5) * 0.25;
		double sharedRatio = 0.35;
		double corridorOffsetM = (participantIdx % 3 - 1) * 8.0;
		double perpAngle = baseAngle + (Math.PI / 2.0);
		double maxDistM = radiusM * (0.55 + 0.45 * random.nextDouble());

		for (int step = 0; step < pointsPerParticipant; step++) {
			double progress = (pointsPerParticipant <= 1) ? 0.0 : (double) step / (pointsPerParticipant - 1);
			double distM = progress * maxDistM;
			double angle = (progress <= sharedRatio) ? ((participantIdx % 2 == 0) ? 0.0 : Math.PI) * 0.0 + (baseAngle * 0.15)
					: baseAngle;
			double jitterNorthM = (random.nextDouble() - 0.5) * 6.0;
			double jitterEastM = (random.nextDouble() - 0.5) * 6.0;
			double northM = Math.sin(angle) * distM + Math.sin(perpAngle) * corridorOffsetM * (1.0 - progress)
					+ jitterNorthM;
			double eastM = Math.cos(angle) * distM + Math.cos(perpAngle) * corridorOffsetM * (1.0 - progress)
					+ jitterEastM;

			double lat = centerLat + (northM / METERS_PER_LAT_DEG);
			double lng = centerLng + (eastM / metersPerLngDeg);
			OffsetDateTime recordedAt = baseTime.minusMinutes(10).plusSeconds(step * 10L);
			points.add(new AcceptedSegmentPoint(lat, lng, SYNTHETIC_ACCURACY_M, recordedAt));
		}
		return points;
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

	public record InjectCommand(int participantCount, Integer pointsPerParticipant, Double centerLat, Double centerLng,
			Integer radiusM, Long seed) {
	}

	public record InjectResult(long alertId, UUID batchId, int participantCount, int pointsInserted, int cellsUpdated,
			long elapsedMs) {
	}

	public record DeleteResult(long alertId, int deletedSyntheticSessions, int deletedSyntheticPoints,
			int recalculatedCells) {
	}

}
