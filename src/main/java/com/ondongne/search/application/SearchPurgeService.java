package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.search.infra.TrackPointRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 경보 해제 시 해당 경보의 수색 원기록({@code track_points})을 전량 파기하고 세션을 {@code PURGED}로 닫는다
 * (contracts/searches.md C4, FR-022, T-4).
 */
@Service
public class SearchPurgeService {

	private final SearchSessionRepository searchSessionRepository;

	private final TrackPointRepository trackPointRepository;

	private final Clock clock;

	public SearchPurgeService(SearchSessionRepository searchSessionRepository, TrackPointRepository trackPointRepository,
			Clock clock) {
		this.searchSessionRepository = searchSessionRepository;
		this.trackPointRepository = trackPointRepository;
		this.clock = clock;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public PurgeResult purgeByAlertId(long alertId) {
		List<SearchSession> sessions = this.searchSessionRepository.findAllByAlertIdOrderByIdAscForUpdate(alertId);
		if (sessions.isEmpty()) {
			return new PurgeResult(alertId, 0, 0, 0);
		}
		List<Long> sessionIds = sessions.stream().map(SearchSession::getId).toList();
		int deletedPoints = this.trackPointRepository.deleteBySessionIds(sessionIds);

		OffsetDateTime now = OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
		int closedActive = 0;
		int purgedSessions = 0;
		for (SearchSession session : sessions) {
			if (session.getStatus() == SearchSessionStatus.PURGED) {
				continue;
			}
			if (session.getStatus() == SearchSessionStatus.ACTIVE) {
				closedActive++;
			}
			session.purge(now);
			purgedSessions++;
		}
		return new PurgeResult(alertId, deletedPoints, closedActive, purgedSessions);
	}

	public record PurgeResult(long alertId, int deletedTrackPoints, int closedActiveSessions, int purgedSessions) {

	}

}
