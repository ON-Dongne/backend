package com.ondongne.alert.sync;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

import com.ondongne.alert.infra.AlertRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 안전Dream 목록 누락 계산 (tasks T035, data-model.md {@code alerts.miss_count}·{@code alerts.visibility}, research 3-4,
 * FR-018). 안전Dream 정상 조회(0건 포함)에서 모든 페이지를 받았을 때만 부른다. 조회 실패, 출처 오류 코드({@code 80}·{@code 99}),
 * 일부 페이지만 받은 회차에는 부르지 않는다.
 * <ul>
 * <li>표시 기한 전 진행 중 안전Dream 경보 중 응답에 있는 것은 누락 0, {@code HIDDEN_MISSING}이면 {@code PUBLIC}</li>
 * <li>응답에 없는 것은 누락 +1, {@value #HIDE_AFTER}회가 되면 {@code PUBLIC}을 {@code HIDDEN_MISSING}으로</li>
 * <li>기한이 지난 경보는 세지 않고, 다시 나와도 {@code HIDDEN_EXPIRED}로 둔다</li>
 * <li>{@code PENDING_REVIEW}는 숨김으로 바꾸지 않는다. {@code DISASTER_SMS}·{@code TEST}·해제 경보는 대상이 아니다</li>
 * </ul>
 * 모든 변경은 {@code status = ACTIVE} 조건을 단 일괄 갱신이라 해제된 경보를 되살리지 않는다(FR-020).
 */
@Component
public class MissTracker {

	private static final Logger log = LoggerFactory.getLogger(MissTracker.class);

	/** 연속으로 이만큼 빠지면 시민 화면에서 숨긴다. */
	static final int HIDE_AFTER = 2;

	/** 실종자 번호는 비어 있지 않으므로 빈 목록 대신 넣어도 어떤 행과도 맞지 않는다. */
	private static final List<String> NONE = List.of("");

	private final AlertRepository alertRepository;

	public MissTracker(AlertRepository alertRepository) {
		this.alertRepository = alertRepository;
	}

	/**
	 * @param seenIds 이번 정상 조회 응답의 실종자 번호 전체(등록 범위 밖 포함)
	 * @return 누락 횟수를 올린 건수
	 */
	@Transactional
	public int apply(Collection<String> seenIds, OffsetDateTime now) {
		Collection<String> ids = seenIds.isEmpty() ? NONE : seenIds;
		int reset = this.alertRepository.resetSeenSafe182(ids, now);
		int expired = this.alertRepository.expireSeenHiddenSafe182(ids, now);
		int missed = this.alertRepository.countMissedSafe182(ids, now);
		int hidden = this.alertRepository.hideMissingSafe182(HIDE_AFTER);
		log.info("safe182 miss tracking seen={} reset={} missed={} hidden={} expired={}", seenIds.size(), reset,
				missed, hidden, expired);
		return missed;
	}

}
