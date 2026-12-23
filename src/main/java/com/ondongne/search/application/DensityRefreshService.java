package com.ondongne.search.application;

import java.time.Clock;
import java.time.Duration;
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
import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.domain.TrackEvaluator;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.domain.TrackEvaluator.EvaluationResult;
import com.ondongne.search.domain.TrackEvaluator.RawPoint;
import com.ondongne.search.infra.DensityCellRepository;
import com.ondongne.search.infra.DensityCellVisitRepository;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.search.infra.TrackPointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발길 밀집도 세션 재조정 및 영향 셀 재집계 서비스 (contracts/density.md).
 * 경보 단위 권고 잠금({@code pg_advisory_xact_lock})으로 파기({@link SearchDensityPurgeService})와 직렬화한다.
 * 진행 중({@code ACTIVE}) 세션에는 실시간 위치 추적 방지를 위해 이탈 지연과 최근 방문 셀 제외 보호 장치를 적용한다.
 */
@Service
public class DensityRefreshService {

	private static final Logger log = LoggerFactory.getLogger(DensityRefreshService.class);

	private final AlertQueryService alertQueryService;

	private final DensityCellVisitRepository visitRepository;

	private final DensityCellRepository cellRepository;

	private final AlertRealtimePublisher realtimePublisher;

	private final SearchSessionRepository searchSessionRepository;

	private final TrackPointRepository trackPointRepository;

	private final TrackEvaluator trackEvaluator;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	private final Duration activeDelay;

	private final int activeTailExcludeCells;

	public DensityRefreshService(AlertQueryService alertQueryService, DensityCellVisitRepository visitRepository,
			DensityCellRepository cellRepository, AlertRealtimePublisher realtimePublisher,
			SearchSessionRepository searchSessionRepository, TrackPointRepository trackPointRepository,
			TrackEvaluator trackEvaluator, TransactionTemplate transactionTemplate, Clock clock,
			@Value("${ondongne.density.active-delay:PT5M}") Duration activeDelay,
			@Value("${ondongne.density.active-tail-exclude-cells:3}") int activeTailExcludeCells) {
		this.alertQueryService = alertQueryService;
		this.visitRepository = visitRepository;
		this.cellRepository = cellRepository;
		this.realtimePublisher = realtimePublisher;
		this.searchSessionRepository = searchSessionRepository;
		this.trackPointRepository = trackPointRepository;
		this.trackEvaluator = trackEvaluator;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
		this.activeDelay = activeDelay;
		this.activeTailExcludeCells = activeTailExcludeCells;
	}

	@Transactional
	public RefreshResult reconcileRealSession(long alertId, long sessionId, long userId,
			SearchSessionStatus sessionStatus, List<List<AcceptedSegmentPoint>> segments) {
		OffsetDateTime now = nowKst();
		Set<String> newCells = (sessionStatus == SearchSessionStatus.ACTIVE)
				? Geohash.collectEligibleActiveCells(segments, now, this.activeDelay, this.activeTailExcludeCells)
				: Geohash.collectVisitedCells(segments);
		return reconcileSession(alertId, "S:" + sessionId, "REAL:" + userId, DensitySourceType.REAL, newCells, now);
	}

	@Transactional
	public RefreshResult reconcileRealSession(long alertId, long sessionId, long userId,
			List<List<AcceptedSegmentPoint>> segments) {
		return reconcileRealSession(alertId, sessionId, userId, SearchSessionStatus.COMPLETED, segments);
	}

	@Transactional
	public RefreshResult reconcileSyntheticSession(long alertId, long syntheticSessionId, int participantNo,
			List<List<AcceptedSegmentPoint>> segments) {
		OffsetDateTime now = nowKst();
		Set<String> newCells = Geohash.collectVisitedCells(segments);
		return reconcileSession(alertId, "SYN:" + syntheticSessionId, "SYNTH:" + participantNo,
				DensitySourceType.SYNTHETIC, newCells, now);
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

	/**
	 * 새 위치 전송이 없어도 이탈 지연 시간이 지난 진행 중 세션의 셀을 공개 밀집도에 반영한다.
	 */
	@Scheduled(fixedDelayString = "${ondongne.density.maturation-sweep-ms:30000}")
	public int sweepMaturedActiveSessions() {
		List<SearchSession> activeSessions = this.searchSessionRepository.findByStatus(SearchSessionStatus.ACTIVE);
		int updatedSessions = 0;
		for (SearchSession candidate : activeSessions) {
			long alertId = candidate.getAlertId();
			long sessionId = candidate.getId();
			try {
				if (!this.alertQueryService.isActive(alertId)) {
					continue;
				}
				Boolean updated = this.transactionTemplate.execute((status) -> {
					if (!this.alertQueryService.isActive(alertId)) {
						return false;
					}
					SearchSession session = this.searchSessionRepository.findByIdForUpdate(sessionId).orElse(null);
					if (session == null || session.getStatus() != SearchSessionStatus.ACTIVE) {
						return false;
					}
					if (!this.alertQueryService.isActive(session.getAlertId())) {
						return false;
					}
					List<RawPoint> allRaw = this.trackPointRepository.findAllOrderedBySession(session.getId());
					EvaluationResult eval = this.trackEvaluator.evaluate(allRaw);
					RefreshResult result = reconcileRealSession(session.getAlertId(), session.getId(),
							session.getUserId(), SearchSessionStatus.ACTIVE, eval.segments());
					return result.affectedCells() > 0 && !result.skippedDueToInactive();
				});
				if (Boolean.TRUE.equals(updated)) {
					updatedSessions++;
				}
			}
			catch (Exception ex) {
				log.warn("진행 중 수색 밀집도 성숙 스윕 실패: alertId={}, sessionId={}, error={}", alertId, sessionId,
						ex.getClass().getSimpleName());
			}
		}
		return updatedSessions;
	}

	private RefreshResult reconcileSession(long alertId, String sessionKey, String participantKey,
			DensitySourceType sourceType, Set<String> newCells, OffsetDateTime now) {
		this.visitRepository.acquireAlertLock(alertId);
		if (!this.alertQueryService.isActive(alertId)) {
			return new RefreshResult(alertId, 0, true);
		}

		Set<String> oldCells = this.visitRepository.findCellHashesBySessionKey(alertId, sessionKey);
		if (oldCells.equals(newCells)) {
			return new RefreshResult(alertId, 0, false);
		}

		// 그대로인 칸은 참여자 수도 그대로이므로 새로 생기거나 빠진 칸만 반영한다
		Set<String> removed = new HashSet<>(oldCells);
		removed.removeAll(newCells);
		Set<String> added = new HashSet<>(newCells);
		added.removeAll(oldCells);
		this.visitRepository.deleteVisits(alertId, sessionKey, removed);
		this.visitRepository.insertVisits(alertId, sessionKey, participantKey, sourceType, added, now);

		Set<String> affected = new HashSet<>(removed);
		affected.addAll(added);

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
