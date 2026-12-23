package com.ondongne.search.application;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.search.application.DensityRefreshService.RefreshResult;
import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.infra.DensityCellVisitRepository;
import com.ondongne.search.infra.RoadFootprintVisitRepository;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.search.infra.SyntheticSessionRepository;
import com.ondongne.search.infra.SyntheticTrackPointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 서버가 뜬 뒤 진행 중 경보의 옛 기록을 지금 길 자료와 가림 규칙으로 다시 계산한다 (008 contracts/road-matching.md 4장).
 *
 * <p>수색마다 따로 커밋한다. 한 번에 묶으면 경보 잠금을 오래 쥐어 그동안 위치 전송이 기다린다.
 */
@Component
public class RoadRebuildRunner {

	private static final Logger log = LoggerFactory.getLogger(RoadRebuildRunner.class);

	private static final Set<SearchSessionStatus> KEPT = Set.of(SearchSessionStatus.ACTIVE,
			SearchSessionStatus.COMPLETED);

	private final AlertQueryService alertQueryService;

	private final SearchSessionRepository searchSessionRepository;

	private final SyntheticSessionRepository syntheticSessionRepository;

	private final SyntheticTrackPointRepository syntheticPointRepository;

	private final DensityCellVisitRepository visitRepository;

	private final RoadFootprintVisitRepository roadVisitRepository;

	private final DensityRefreshService refreshService;

	private final RoadFootprintCalculator roadCalculator;

	private final RoadStore roads;

	private final TransactionTemplate transactionTemplate;

	private final boolean enabled;

	public RoadRebuildRunner(AlertQueryService alertQueryService, SearchSessionRepository searchSessionRepository,
			SyntheticSessionRepository syntheticSessionRepository,
			SyntheticTrackPointRepository syntheticPointRepository, DensityCellVisitRepository visitRepository,
			RoadFootprintVisitRepository roadVisitRepository, DensityRefreshService refreshService,
			RoadFootprintCalculator roadCalculator, RoadStore roads, TransactionTemplate transactionTemplate,
			RoadProperties properties) {
		this.alertQueryService = alertQueryService;
		this.searchSessionRepository = searchSessionRepository;
		this.syntheticSessionRepository = syntheticSessionRepository;
		this.syntheticPointRepository = syntheticPointRepository;
		this.visitRepository = visitRepository;
		this.roadVisitRepository = roadVisitRepository;
		this.refreshService = refreshService;
		this.roadCalculator = roadCalculator;
		this.roads = roads;
		this.transactionTemplate = transactionTemplate;
		this.enabled = properties.getFootprint().isRebuildOnStart();
	}

	/** 다시 계산하는 동안에도 조회와 참여가 되도록 다른 스레드에서 한다. */
	@EventListener(ApplicationReadyEvent.class)
	void startInBackground() {
		if (this.enabled) {
			Thread thread = new Thread(this::rebuildAll, "road-rebuild");
			thread.setDaemon(true);
			thread.start();
		}
	}

	/** 달라진 수색 수를 돌려준다. */
	public int rebuildAll() {
		this.roadCalculator.forgetAll();
		int changed = 0;
		for (Alert alert : this.alertQueryService.listActiveForAdmin()) {
			changed += rebuild(alert.getId());
		}
		log.info("진행 중 경보의 발길을 다시 계산했다: changedSessions={}", changed);
		return changed;
	}

	private int rebuild(long alertId) {
		// 지금 길 자료로 계산한 결과가 있으면 가림 규칙도 이미 지났다
		Set<String> done = this.roads.version()
			.map((version) -> this.roadVisitRepository.findSessionKeys(alertId, version))
			.orElseGet(HashSet::new);
		int changed = 0;
		for (SearchSession session : this.searchSessionRepository.findByAlertIdAndStatusInOrderByIdAsc(alertId, KEPT)) {
			if (!done.contains("S:" + session.getId()) && refreshReal(alertId, session.getId())) {
				changed++;
			}
		}
		for (Map.Entry<Long, Integer> synthetic : this.syntheticSessionRepository.findParticipantNos(alertId).entrySet()) {
			if (!done.contains("SYN:" + synthetic.getKey())
					&& refreshSynthetic(alertId, synthetic.getKey(), synthetic.getValue())) {
				changed++;
			}
		}
		return changed;
	}

	private boolean refreshReal(long alertId, long sessionId) {
		try {
			return this.refreshService.refreshStoredSession(sessionId, KEPT).map(RefreshResult::changed).orElse(false);
		}
		catch (RuntimeException ex) {
			return logFailure(alertId, "S:" + sessionId, ex);
		}
	}

	private boolean refreshSynthetic(long alertId, long sessionId, int participantNo) {
		try {
			return Boolean.TRUE.equals(this.transactionTemplate.execute((status) -> {
				// 잠금을 먼저 잡아야 그사이 지워진 합성 경로가 되살아나지 않는다
				this.visitRepository.acquireAlertLock(alertId);
				List<AcceptedSegmentPoint> points = this.syntheticPointRepository.findAllBySession(sessionId);
				return !points.isEmpty() && this.refreshService
					.reconcileSyntheticSession(alertId, sessionId, participantNo, List.of(points))
					.changed();
			}));
		}
		catch (RuntimeException ex) {
			return logFailure(alertId, "SYN:" + sessionId, ex);
		}
	}

	private static boolean logFailure(long alertId, String sessionKey, RuntimeException ex) {
		log.warn("발길 다시 계산 실패: alertId={}, session={}, error={}", alertId, sessionKey,
				ex.getClass().getSimpleName());
		return false;
	}

}
