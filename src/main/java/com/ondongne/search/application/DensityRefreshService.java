package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import com.ondongne.search.domain.DensitySourceType;
import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.infra.DensityCellRepository;
import com.ondongne.search.infra.DensityCellVisitRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 발길 밀집도 세션 재조정 및 영향 셀 재집계 서비스 (contracts/density.md).
 * 경보 단위 권고 잠금({@code pg_advisory_xact_lock})으로 파기({@link SearchDensityPurgeService})와 직렬화한다.
 */
@Service
public class DensityRefreshService {

	private final AlertQueryService alertQueryService;

	private final DensityCellVisitRepository visitRepository;

	private final DensityCellRepository cellRepository;

	private final AlertRealtimePublisher realtimePublisher;

	private final Clock clock;

	public DensityRefreshService(AlertQueryService alertQueryService, DensityCellVisitRepository visitRepository,
			DensityCellRepository cellRepository, AlertRealtimePublisher realtimePublisher, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.visitRepository = visitRepository;
		this.cellRepository = cellRepository;
		this.realtimePublisher = realtimePublisher;
		this.clock = clock;
	}

	@Transactional
	public RefreshResult reconcileRealSession(long alertId, long sessionId, long userId,
			List<List<AcceptedSegmentPoint>> segments) {
		return reconcileSession(alertId, "S:" + sessionId, "REAL:" + userId, DensitySourceType.REAL, segments);
	}

	@Transactional
	public RefreshResult reconcileSyntheticSession(long alertId, long syntheticSessionId, int participantNo,
			List<List<AcceptedSegmentPoint>> segments) {
		return reconcileSession(alertId, "SYN:" + syntheticSessionId, "SYNTH:" + participantNo,
				DensitySourceType.SYNTHETIC, segments);
	}

	@Transactional
	public void recalculateAffectedCells(long alertId, Set<String> affectedCellHashes) {
		if (affectedCellHashes == null || affectedCellHashes.isEmpty()) {
			return;
		}
		this.visitRepository.acquireAlertLock(alertId);
		Map<String, Integer> counts = this.visitRepository.countDistinctParticipants(alertId, affectedCellHashes);
		this.cellRepository.applyCounts(alertId, affectedCellHashes, counts, nowKst());
		this.realtimePublisher.publishDensityUpdated(alertId);
	}

	private RefreshResult reconcileSession(long alertId, String sessionKey, String participantKey,
			DensitySourceType sourceType, List<List<AcceptedSegmentPoint>> segments) {
		this.visitRepository.acquireAlertLock(alertId);
		if (!this.alertQueryService.isActive(alertId)) {
			return new RefreshResult(alertId, 0, true);
		}

		OffsetDateTime now = nowKst();
		Set<String> oldCells = this.visitRepository.deleteBySessionKey(alertId, sessionKey);
		Set<String> newCells = Geohash.collectVisitedCells(segments);
		this.visitRepository.insertVisits(alertId, sessionKey, participantKey, sourceType, newCells, now);

		Set<String> affected = new HashSet<>(oldCells);
		affected.addAll(newCells);
		if (affected.isEmpty()) {
			return new RefreshResult(alertId, 0, false);
		}

		Map<String, Integer> counts = this.visitRepository.countDistinctParticipants(alertId, affected);
		this.cellRepository.applyCounts(alertId, affected, counts, now);
		this.realtimePublisher.publishDensityUpdated(alertId);
		return new RefreshResult(alertId, affected.size(), false);
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

	public record RefreshResult(long alertId, int affectedCells, boolean skippedDueToInactive) {
	}

}
