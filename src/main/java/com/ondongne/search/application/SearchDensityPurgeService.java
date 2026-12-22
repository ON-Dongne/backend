package com.ondongne.search.application;

import com.ondongne.search.infra.DensityCellRepository;
import com.ondongne.search.infra.DensityCellVisitRepository;
import com.ondongne.search.infra.SyntheticSessionRepository;
import com.ondongne.search.infra.SyntheticTrackPointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 경보 해제 시 밀집도 집계 및 합성 참여자 경로를 전량 파기하는 서비스 (C4, T-7).
 * 여러 번 호출해도 오류 없이 0건 삭제로 처리되는 멱등 동작을 보장한다.
 */
@Service
public class SearchDensityPurgeService {

	private static final Logger log = LoggerFactory.getLogger(SearchDensityPurgeService.class);

	private final DensityCellVisitRepository visitRepository;

	private final DensityCellRepository cellRepository;

	private final SyntheticTrackPointRepository syntheticPointRepository;

	private final SyntheticSessionRepository syntheticSessionRepository;

	public SearchDensityPurgeService(DensityCellVisitRepository visitRepository, DensityCellRepository cellRepository,
			SyntheticTrackPointRepository syntheticPointRepository,
			SyntheticSessionRepository syntheticSessionRepository) {
		this.visitRepository = visitRepository;
		this.cellRepository = cellRepository;
		this.syntheticPointRepository = syntheticPointRepository;
		this.syntheticSessionRepository = syntheticSessionRepository;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public DensityPurgeResult purgeByAlertId(long alertId) {
		this.visitRepository.acquireAlertLock(alertId);
		int deletedVisits = this.visitRepository.deleteAllByAlertId(alertId);
		int deletedCells = this.cellRepository.deleteAllByAlertId(alertId);
		int deletedSyntheticPoints = this.syntheticPointRepository.deleteByAlertId(alertId);
		int deletedSyntheticSessions = this.syntheticSessionRepository.deleteByAlertId(alertId);
		if (deletedVisits > 0 || deletedCells > 0 || deletedSyntheticPoints > 0 || deletedSyntheticSessions > 0) {
			log.info(
					"density purge alertId={} visits={} cells={} syntheticPoints={} syntheticSessions={}",
					alertId, deletedVisits, deletedCells, deletedSyntheticPoints, deletedSyntheticSessions);
		}
		return new DensityPurgeResult(alertId, deletedVisits, deletedCells, deletedSyntheticPoints,
				deletedSyntheticSessions);
	}

	public record DensityPurgeResult(long alertId, int deletedVisits, int deletedCells, int deletedSyntheticPoints,
			int deletedSyntheticSessions) {
	}

}
