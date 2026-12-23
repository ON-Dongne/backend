package com.ondongne.search.application;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import com.ondongne.report.application.AdminMetricsQueryService;
import com.ondongne.report.application.AdminMetricsQueryService.AdminMetrics;
import com.ondongne.search.api.dto.FinishSearchResponse;
import com.ondongne.search.api.dto.MyRoadResponse;
import com.ondongne.search.api.dto.MySearchItemResponse;
import com.ondongne.search.api.dto.MySearchesResponse;
import com.ondongne.search.api.dto.SearchSessionResponse;
import com.ondongne.search.api.dto.SegmentPointResponse;
import com.ondongne.search.api.dto.TrackBatchResponse;
import com.ondongne.search.api.dto.TrackBatchResponse.BatchSummary;
import com.ondongne.search.api.dto.TrackPointInput;
import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.domain.TrackEvaluator;
import com.ondongne.search.domain.TrackEvaluator.EvaluatedPoint;
import com.ondongne.search.domain.TrackEvaluator.EvaluationResult;
import com.ondongne.search.domain.TrackEvaluator.RawPoint;
import com.ondongne.search.domain.TrackFilterStatus;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.search.infra.TrackPointRepository;
import com.ondongne.search.infra.TrackPointRepository.DraftPoint;
import com.ondongne.search.infra.TrackPointRepository.StoredPoint;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 수색 세션 시작·복구·위치 기록 서비스 (contracts/searches.md).
 *
 * <p>{@code FOR UPDATE} 행 잠금을 잡기 전에 먼저 경보 활성 여부를 확인하고, 이미 해제된 경보라면 잠금 없이
 * {@link SearchPurgeService#purgeByAlertId(long)}로 자가 정리해 데드락을 방지한다.
 */
@Service
public class SearchSessionService {

	private final AlertQueryService alertQueryService;

	private final SearchSessionRepository searchSessionRepository;

	private final TrackPointRepository trackPointRepository;

	private final SearchPurgeService searchPurgeService;

	private final SearchDensityPurgeService searchDensityPurgeService;

	private final DensityRefreshService densityRefreshService;

	private final MyRoadReader myRoadReader;

	private final AdminMetricsQueryService adminMetricsQueryService;

	private final AlertRealtimePublisher realtimePublisher;

	private final TrackEvaluator trackEvaluator;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public SearchSessionService(AlertQueryService alertQueryService, SearchSessionRepository searchSessionRepository,
			TrackPointRepository trackPointRepository, SearchPurgeService searchPurgeService,
			SearchDensityPurgeService searchDensityPurgeService, DensityRefreshService densityRefreshService,
			MyRoadReader myRoadReader, AdminMetricsQueryService adminMetricsQueryService, AlertRealtimePublisher realtimePublisher,
			TrackEvaluator trackEvaluator, TransactionTemplate transactionTemplate, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.searchSessionRepository = searchSessionRepository;
		this.trackPointRepository = trackPointRepository;
		this.searchPurgeService = searchPurgeService;
		this.searchDensityPurgeService = searchDensityPurgeService;
		this.densityRefreshService = densityRefreshService;
		this.myRoadReader = myRoadReader;
		this.adminMetricsQueryService = adminMetricsQueryService;
		this.realtimePublisher = realtimePublisher;
		this.trackEvaluator = trackEvaluator;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	/**
	 * 수색을 시작하거나 같은 경보의 진행 중 세션을 복구한다. 타 경보에서 진행 중이면 {@code 409 ALREADY_SEARCHING}.
	 */
	public StartResult startOrResume(long userId, long alertId) {
		Optional<SearchSession> preExisting = this.searchSessionRepository.findByUserIdAndStatus(userId,
				SearchSessionStatus.ACTIVE);
		if (preExisting.isPresent() && !this.alertQueryService.isActive(preExisting.get().getAlertId())) {
			long staleAlertId = preExisting.get().getAlertId();
			purgeIfOfficiallyReleased(staleAlertId);
			if (staleAlertId == alertId) {
				throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
			}
		}

		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			purgeIfOfficiallyReleased(alertId);
			throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
		}

		try {
			return this.transactionTemplate.execute((status) -> doStartOrResume(userId, alertId));
		}
		catch (DataIntegrityViolationException ex) {
			return this.transactionTemplate.execute((status) -> recoverAfterConcurrentInsert(userId, alertId));
		}
	}

	private StartResult doStartOrResume(long userId, long alertId) {
		Optional<SearchSession> existingOpt = this.searchSessionRepository.findByUserIdAndStatus(userId,
				SearchSessionStatus.ACTIVE);
		if (existingOpt.isPresent()) {
			SearchSession existing = existingOpt.get();
			if (!existing.getAlertId().equals(alertId)) {
				throw new BusinessException(ErrorCode.ALREADY_SEARCHING);
			}
			EvaluationResult eval = evaluateSession(existing.getId());
			return new StartResult(toResponse(existing, true, eval), false);
		}

		if (!this.alertQueryService.isJoinable(alertId)) {
			if (!this.alertQueryService.isCitizenVisible(alertId)) {
				purgeIfOfficiallyReleased(alertId);
				throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
			}
			throw new BusinessException(ErrorCode.ALERT_NOT_JOINABLE);
		}
		SearchSession created = this.searchSessionRepository
			.saveAndFlush(SearchSession.start(alertId, userId, nowKst()));
		scheduleKpiPublish(alertId);
		return new StartResult(toResponse(created, false, emptyEvaluation()), true);
	}

	private StartResult recoverAfterConcurrentInsert(long userId, long alertId) {
		SearchSession existing = this.searchSessionRepository.findByUserIdAndStatus(userId, SearchSessionStatus.ACTIVE)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALREADY_SEARCHING));
		if (!existing.getAlertId().equals(alertId)) {
			throw new BusinessException(ErrorCode.ALREADY_SEARCHING);
		}
		EvaluationResult eval = evaluateSession(existing.getId());
		return new StartResult(toResponse(existing, true, eval), false);
	}

	/**
	 * 현재 사용자의 진행 중 세션을 조회한다. 없거나 경보가 해제됐으면 비어 있음({@code 204}).
	 */
	public Optional<SearchSessionResponse> getActive(long userId) {
		Optional<SearchSession> activeOpt = this.searchSessionRepository.findByUserIdAndStatus(userId,
				SearchSessionStatus.ACTIVE);
		if (activeOpt.isEmpty()) {
			return Optional.empty();
		}
		SearchSession active = activeOpt.get();
		if (!this.alertQueryService.isActive(active.getAlertId())) {
			purgeIfOfficiallyReleased(active.getAlertId());
			return Optional.empty();
		}
		EvaluationResult eval = evaluateSession(active.getId());
		return Optional.of(toResponse(active, true, eval));
	}

	/**
	 * 세션 상세 조회 (본인·ACTIVE·경보 활성 한정).
	 */
	public SearchSessionResponse getSession(long userId, long sessionId) {
		SearchSession session = requireOwnedSessionPrecheck(userId, sessionId);
		EvaluationResult eval = evaluateSession(session.getId());
		return toResponse(session, true, eval);
	}

	/**
	 * 위치 묶음 저장 및 결정적 재판정.
	 */
	public TrackBatchResponse appendTracks(long userId, long sessionId, List<TrackPointInput> points) {
		requireOwnedSessionPrecheck(userId, sessionId);
		try {
			TrackBatchOutcome outcome = this.transactionTemplate
				.execute((status) -> doAppendTracks(userId, sessionId, points));
			// 경보 잠금을 놓은 뒤에 맞춘다. 실패해도 위치는 이미 저장됐다
			return outcome.toResponse(this.myRoadReader.read(sessionId, outcome.evaluation().segments()));
		}
		catch (LateReleaseDetectedException ex) {
			purgeIfOfficiallyReleased(ex.alertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
	}

	private TrackBatchOutcome doAppendTracks(long userId, long sessionId, List<TrackPointInput> rawInputs) {
		SearchSession session = this.searchSessionRepository.findByIdForUpdate(sessionId)
			.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		if (!session.getUserId().equals(userId)) {
			throw new BusinessException(ErrorCode.FORBIDDEN);
		}
		if (session.getStatus() == SearchSessionStatus.PURGED) {
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (!this.alertQueryService.isActive(session.getAlertId())) {
			throw new LateReleaseDetectedException(session.getAlertId());
		}
		if (session.getStatus() == SearchSessionStatus.COMPLETED) {
			throw new BusinessException(ErrorCode.SESSION_ENDED);
		}

		IngestOutcome outcome = ingestAndEvaluate(session, rawInputs);
		DensityRefreshService.RefreshResult refresh = this.densityRefreshService
			.reconcileRealSession(session.getAlertId(), session.getId(), session.getUserId(),
					SearchSessionStatus.ACTIVE, outcome.evaluation().segments());
		if (refresh.skippedDueToInactive()) {
			throw new LateReleaseDetectedException(session.getAlertId());
		}

		int acceptedCount = 0;
		int rejectedAccuracyCount = 0;
		int rejectedSpeedCount = 0;
		for (EvaluatedPoint point : outcome.evaluation().points()) {
			if (!outcome.newlyAddedSeqs().contains(point.clientSeq())) {
				continue;
			}
			if (point.filterStatus() == TrackFilterStatus.ACCEPTED) {
				acceptedCount++;
			}
			else if (point.filterStatus() == TrackFilterStatus.REJECTED_ACCURACY) {
				rejectedAccuracyCount++;
			}
			else if (point.filterStatus() == TrackFilterStatus.REJECTED_SPEED) {
				rejectedSpeedCount++;
			}
		}

		BatchSummary batch = new BatchSummary(rawInputs.size(), acceptedCount, outcome.duplicateCount(),
				rejectedAccuracyCount, rejectedSpeedCount);
		return new TrackBatchOutcome(session.getId(), session.getStatus(), outcome.evaluation(), batch);
	}

	/**
	 * 잔여 위치 묶음을 한 트랜잭션에 반영한 뒤 세션을 종료한다 (FR-019, FR-020).
	 */
	public FinishSearchResponse finishSession(long userId, long sessionId, List<TrackPointInput> rawInputs) {
		List<TrackPointInput> points = (rawInputs == null) ? List.of() : rawInputs;
		requireOwnedSessionPrecheck(userId, sessionId, true);
		try {
			return this.transactionTemplate.execute((status) -> doFinishSession(userId, sessionId, points));
		}
		catch (LateReleaseDetectedException ex) {
			purgeIfOfficiallyReleased(ex.alertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
	}

	private FinishSearchResponse doFinishSession(long userId, long sessionId, List<TrackPointInput> points) {
		SearchSession session = this.searchSessionRepository.findByIdForUpdate(sessionId)
			.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		if (!session.getUserId().equals(userId)) {
			throw new BusinessException(ErrorCode.FORBIDDEN);
		}
		if (session.getStatus() == SearchSessionStatus.PURGED) {
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (!this.alertQueryService.isActive(session.getAlertId())) {
			throw new LateReleaseDetectedException(session.getAlertId());
		}
		if (session.getStatus() == SearchSessionStatus.COMPLETED) {
			if (points.isEmpty()) {
				return FinishSearchResponse.of(session);
			}
			Set<Integer> requestedSeqs = new HashSet<>();
			for (TrackPointInput input : points) {
				requestedSeqs.add(input.clientSeq());
			}
			Set<Integer> existingSeqs = this.trackPointRepository.findExistingClientSeqs(sessionId, requestedSeqs);
			if (existingSeqs.containsAll(requestedSeqs)) {
				return FinishSearchResponse.of(session);
			}
			throw new BusinessException(ErrorCode.SESSION_ENDED);
		}

		EvaluationResult eval;
		if (!points.isEmpty()) {
			eval = ingestAndEvaluate(session, points).evaluation();
		}
		else {
			eval = evaluateSession(sessionId);
		}
		session.complete(nowKst());
		DensityRefreshService.RefreshResult refresh = this.densityRefreshService
			.reconcileRealSession(session.getAlertId(), session.getId(), session.getUserId(),
					SearchSessionStatus.COMPLETED, eval.segments());
		if (refresh.skippedDueToInactive()) {
			throw new LateReleaseDetectedException(session.getAlertId());
		}
		scheduleKpiPublish(session.getAlertId());
		return FinishSearchResponse.of(session);
	}

	/**
	 * 마이 화면 누적 통계와 수색 기록 목록을 반환한다. 해제된 경보의 비파기 세션은 먼저 자가 정리한다 (FR-023, FR-024).
	 */
	public MySearchesResponse getMySearches(long userId) {
		List<SearchSession> sessions = this.searchSessionRepository.findByUserIdOrderByStartedAtDesc(userId);
		Set<Long> alertIdsToCheck = new LinkedHashSet<>();
		for (SearchSession session : sessions) {
			if (session.getStatus() != SearchSessionStatus.PURGED) {
				alertIdsToCheck.add(session.getAlertId());
			}
		}

		boolean purgedAny = false;
		for (Long alertId : alertIdsToCheck) {
			if (this.alertQueryService.isReleased(alertId)) {
				purgeIfOfficiallyReleased(alertId);
				purgedAny = true;
			}
		}
		if (purgedAny) {
			sessions = this.searchSessionRepository.findByUserIdOrderByStartedAtDesc(userId);
		}

		OffsetDateTime now = nowKst();
		int totalCompletedCount = 0;
		long totalDistanceM = 0L;
		List<MySearchItemResponse> items = new ArrayList<>(sessions.size());
		for (SearchSession session : sessions) {
			SearchSessionStatus status = session.getStatus();
			OffsetDateTime startedAt = TimeConfig.toKst(session.getStartedAt());
			OffsetDateTime endedAt = (status == SearchSessionStatus.ACTIVE) ? null
					: TimeConfig.toKst(session.getEndedAt());
			OffsetDateTime durationEnd = (endedAt != null) ? endedAt : now;
			long durationSeconds = Math.max(0L, Duration.between(startedAt, durationEnd).getSeconds());
			Long alertId = (status == SearchSessionStatus.PURGED) ? null : session.getAlertId();
			int distanceM = session.getDistanceM();

			if (status == SearchSessionStatus.COMPLETED || status == SearchSessionStatus.PURGED) {
				totalCompletedCount++;
				totalDistanceM += distanceM;
			}
			items.add(new MySearchItemResponse(session.getId(), status.name(), alertId, startedAt, endedAt,
					durationSeconds, distanceM));
		}
		return new MySearchesResponse(totalCompletedCount, totalDistanceM, items);
	}

	private IngestOutcome ingestAndEvaluate(SearchSession session, List<TrackPointInput> rawInputs) {
		long sessionId = session.getId();
		List<TrackPointInput> deduped = new ArrayList<>();
		Set<Integer> seenInRequest = new HashSet<>();
		for (TrackPointInput input : rawInputs) {
			if (seenInRequest.add(input.clientSeq())) {
				deduped.add(input);
			}
		}
		int inRequestDuplicates = rawInputs.size() - deduped.size();

		Set<Integer> existingSeqs = this.trackPointRepository.findExistingClientSeqs(sessionId, seenInRequest);
		List<DraftPoint> newDrafts = new ArrayList<>();
		Set<Integer> newlyAddedSeqs = new LinkedHashSet<>();
		for (TrackPointInput input : deduped) {
			if (!existingSeqs.contains(input.clientSeq())) {
				newDrafts.add(new DraftPoint(input.clientSeq(), input.lat(), input.lng(), input.accuracyM(),
						input.recordedAt()));
				newlyAddedSeqs.add(input.clientSeq());
			}
		}
		int duplicateCount = inRequestDuplicates + (deduped.size() - newDrafts.size());

		this.trackPointRepository.insertIgnoreDuplicates(sessionId, newDrafts, nowKst());
		// 늦게 온 점이 앞의 판정을 바꿀 수 있어 판정은 전체로 하고, 저장은 달라진 점만 한다
		Map<Long, StoredPoint> stored = new HashMap<>();
		List<RawPoint> allRaw = new ArrayList<>();
		for (StoredPoint point : this.trackPointRepository.findAllStoredBySession(sessionId)) {
			stored.put(point.point().pointId(), point);
			allRaw.add(point.point());
		}
		EvaluationResult eval = this.trackEvaluator.evaluate(allRaw);
		this.trackPointRepository.updateEvaluations(
				eval.points().stream().filter((point) -> stored.get(point.pointId()).differsFrom(point)).toList());
		session.updateEvaluation(eval.distanceM(), eval.validPointCount());
		return new IngestOutcome(eval, newlyAddedSeqs, duplicateCount);
	}

	private SearchSession requireOwnedSessionPrecheck(long userId, long sessionId) {
		return requireOwnedSessionPrecheck(userId, sessionId, false);
	}

	private SearchSession requireOwnedSessionPrecheck(long userId, long sessionId, boolean allowCompleted) {
		SearchSession session = this.searchSessionRepository.findById(sessionId)
			.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		if (!session.getUserId().equals(userId)) {
			throw new BusinessException(ErrorCode.FORBIDDEN);
		}
		if (session.getStatus() == SearchSessionStatus.PURGED) {
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (!this.alertQueryService.isActive(session.getAlertId())) {
			purgeIfOfficiallyReleased(session.getAlertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (!allowCompleted && session.getStatus() == SearchSessionStatus.COMPLETED) {
			throw new BusinessException(ErrorCode.SESSION_ENDED);
		}
		return session;
	}

	/**
	 * 영구 파기는 공식 해제({@code RELEASED}) 상태일 때만 실행해 조회 실패나 미검출로 기록을 지우지 않는다 (헌법 V).
	 */
	private void purgeIfOfficiallyReleased(long alertId) {
		if (this.alertQueryService.isReleased(alertId)) {
			this.searchPurgeService.purgeByAlertId(alertId);
			this.searchDensityPurgeService.purgeByAlertId(alertId);
		}
	}

	private void scheduleKpiPublish(long alertId) {
		if (TransactionSynchronizationManager.isActualTransactionActive()
				&& TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					AdminMetrics metrics = SearchSessionService.this.adminMetricsQueryService.getMetrics(alertId);
					SearchSessionService.this.realtimePublisher.publishKpiUpdated(alertId, metrics.activeSearchers(),
							metrics.unhandledReports());
				}
			});
		}
		else {
			AdminMetrics metrics = this.adminMetricsQueryService.getMetrics(alertId);
			this.realtimePublisher.publishKpiUpdated(alertId, metrics.activeSearchers(), metrics.unhandledReports());
		}
	}

	private SearchSessionResponse toResponse(SearchSession session, boolean resumed, EvaluationResult evaluation) {
		return SearchSessionResponse.of(session, resumed, evaluation,
				this.myRoadReader.read(session.getId(), evaluation.segments()));
	}

	private EvaluationResult evaluateSession(long sessionId) {
		List<RawPoint> allRaw = this.trackPointRepository.findAllOrderedBySession(sessionId);
		return this.trackEvaluator.evaluate(allRaw);
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

	private static EvaluationResult emptyEvaluation() {
		return new EvaluationResult(0, 0, 0, List.of(), List.of());
	}

	public record StartResult(SearchSessionResponse body, boolean created) {

	}

	private record IngestOutcome(EvaluationResult evaluation, Set<Integer> newlyAddedSeqs, int duplicateCount) {

	}

	private record TrackBatchOutcome(long sessionId, SearchSessionStatus status, EvaluationResult evaluation,
			BatchSummary batch) {

		private TrackBatchResponse toResponse(MyRoadResponse myRoad) {
			List<List<SegmentPointResponse>> segments = this.evaluation.segments()
				.stream()
				.map((seg) -> seg.stream().map(SegmentPointResponse::from).toList())
				.toList();
			return new TrackBatchResponse(this.sessionId, this.status.name(), this.evaluation.distanceM(),
					this.evaluation.validPointCount(), this.evaluation.lastClientSeq(), this.batch, segments, myRoad);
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

}
