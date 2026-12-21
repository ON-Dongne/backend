package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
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

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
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

	private final TrackEvaluator trackEvaluator;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public SearchSessionService(AlertQueryService alertQueryService, SearchSessionRepository searchSessionRepository,
			TrackPointRepository trackPointRepository, SearchPurgeService searchPurgeService,
			TrackEvaluator trackEvaluator, TransactionTemplate transactionTemplate, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.searchSessionRepository = searchSessionRepository;
		this.trackPointRepository = trackPointRepository;
		this.searchPurgeService = searchPurgeService;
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
			this.searchPurgeService.purgeByAlertId(staleAlertId);
			if (staleAlertId == alertId) {
				throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
			}
		}

		if (!this.alertQueryService.isActive(alertId)) {
			this.searchPurgeService.purgeByAlertId(alertId);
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
			return new StartResult(SearchSessionResponse.of(existing, true, eval), false);
		}

		SearchSession created = this.searchSessionRepository
			.saveAndFlush(SearchSession.start(alertId, userId, nowKst()));
		return new StartResult(SearchSessionResponse.of(created, false, emptyEvaluation()), true);
	}

	private StartResult recoverAfterConcurrentInsert(long userId, long alertId) {
		SearchSession existing = this.searchSessionRepository.findByUserIdAndStatus(userId, SearchSessionStatus.ACTIVE)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALREADY_SEARCHING));
		if (!existing.getAlertId().equals(alertId)) {
			throw new BusinessException(ErrorCode.ALREADY_SEARCHING);
		}
		EvaluationResult eval = evaluateSession(existing.getId());
		return new StartResult(SearchSessionResponse.of(existing, true, eval), false);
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
			this.searchPurgeService.purgeByAlertId(active.getAlertId());
			return Optional.empty();
		}
		EvaluationResult eval = evaluateSession(active.getId());
		return Optional.of(SearchSessionResponse.of(active, true, eval));
	}

	/**
	 * 세션 상세 조회 (본인·ACTIVE·경보 활성 한정).
	 */
	public SearchSessionResponse getSession(long userId, long sessionId) {
		SearchSession session = requireOwnedSessionPrecheck(userId, sessionId);
		EvaluationResult eval = evaluateSession(session.getId());
		return SearchSessionResponse.of(session, true, eval);
	}

	/**
	 * 위치 묶음 저장 및 결정적 재판정.
	 */
	public TrackBatchResponse appendTracks(long userId, long sessionId, List<TrackPointInput> points) {
		requireOwnedSessionPrecheck(userId, sessionId);
		try {
			return this.transactionTemplate.execute((status) -> doAppendTracks(userId, sessionId, points));
		}
		catch (LateReleaseDetectedException ex) {
			this.searchPurgeService.purgeByAlertId(ex.alertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
	}

	private TrackBatchResponse doAppendTracks(long userId, long sessionId, List<TrackPointInput> rawInputs) {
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
		List<RawPoint> allRaw = this.trackPointRepository.findAllOrderedBySession(sessionId);
		EvaluationResult eval = this.trackEvaluator.evaluate(allRaw);
		this.trackPointRepository.updateEvaluations(eval.points());
		session.updateEvaluation(eval.distanceM(), eval.validPointCount());

		int acceptedCount = 0;
		int rejectedAccuracyCount = 0;
		int rejectedSpeedCount = 0;
		for (EvaluatedPoint point : eval.points()) {
			if (!newlyAddedSeqs.contains(point.clientSeq())) {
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

		List<List<SegmentPointResponse>> segments = eval.segments()
			.stream()
			.map((seg) -> seg.stream().map(SegmentPointResponse::from).toList())
			.toList();

		BatchSummary batch = new BatchSummary(rawInputs.size(), acceptedCount, duplicateCount, rejectedAccuracyCount,
				rejectedSpeedCount);
		return new TrackBatchResponse(session.getId(), session.getStatus().name(), eval.distanceM(),
				eval.validPointCount(), eval.lastClientSeq(), batch, segments);
	}

	private SearchSession requireOwnedSessionPrecheck(long userId, long sessionId) {
		SearchSession session = this.searchSessionRepository.findById(sessionId)
			.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		if (!session.getUserId().equals(userId)) {
			throw new BusinessException(ErrorCode.FORBIDDEN);
		}
		if (session.getStatus() == SearchSessionStatus.PURGED) {
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (!this.alertQueryService.isActive(session.getAlertId())) {
			this.searchPurgeService.purgeByAlertId(session.getAlertId());
			throw new BusinessException(ErrorCode.ALERT_RELEASED);
		}
		if (session.getStatus() == SearchSessionStatus.COMPLETED) {
			throw new BusinessException(ErrorCode.SESSION_ENDED);
		}
		return session;
	}

	private EvaluationResult evaluateSession(long sessionId) {
		List<RawPoint> allRaw = this.trackPointRepository.findAllOrderedBySession(sessionId);
		return this.trackEvaluator.evaluate(allRaw);
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock).atZoneSameInstant(TimeConfig.KST).toOffsetDateTime();
	}

	private static EvaluationResult emptyEvaluation() {
		return new EvaluationResult(0, 0, 0, List.of(), List.of());
	}

	public record StartResult(SearchSessionResponse body, boolean created) {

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
