package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.domain.SourceState;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.domain.UnverifiedReason;
import com.ondongne.alert.domain.VerificationResult;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.SourceStateRepository;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 출처별 검증·호출 상태 (data-model.md {@code source_states}, research 1-2·4절). 마지막 호출·성공 시각, 연속 실패 횟수, 미검증
 * 사유를 호출 결과에 맞춰 고치고, 관리자의 변환 확인으로 출처를 검증한다(FR-010·011).
 */
@Service
@Transactional
public class SourceStateService {

	private static final Logger log = LoggerFactory.getLogger(SourceStateService.class);

	/** 이 횟수만큼 연속으로 실패하면 미검증 사유를 {@code SOURCE_DOWN}으로 바꾼다. */
	static final int SOURCE_DOWN_AFTER = 3;

	private final SourceStateRepository repository;

	private final AlertRepository alertRepository;

	private final Clock clock;

	public SourceStateService(SourceStateRepository repository, AlertRepository alertRepository, Clock clock) {
		this.repository = repository;
		this.alertRepository = alertRepository;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public SourceState get(AlertSource source) {
		return this.repository.findById(source)
			.orElseThrow(() -> new IllegalStateException("출처 상태 행이 없다: " + source));
	}

	/** 두 수집 출처의 상태를 {@code DISASTER_SMS}, {@code SAFE182} 순으로 준다(관제 화면). */
	@Transactional(readOnly = true)
	public List<SourceState> list() {
		return List.of(get(AlertSource.DISASTER_SMS), get(AlertSource.SAFE182));
	}

	@Transactional(readOnly = true)
	public boolean isVerified(AlertSource source) {
		return get(source).isVerified();
	}

	/**
	 * 호출 결과를 반영한다. 아직 검증되지 않은 출처는 결과에서 미검증 사유를 다시 정한다({@link #nextReason}).
	 * @param sourceCode 출처 결과 코드 또는 HTTP 상태. 없으면 {@code null}
	 */
	public SourceState recordCall(AlertSource source, SyncResult result, String sourceCode, OffsetDateTime calledAt) {
		SourceState state = get(source);
		state.recordCall(result, calledAt);
		if (!state.isVerified()) {
			UnverifiedReason next = nextReason(state.getUnverifiedReason(), result, sourceCode,
					state.getConsecutiveFailures());
			if (next != state.getUnverifiedReason()) {
				state.markUnverified(next);
			}
		}
		return state;
	}

	/**
	 * 관리자가 대기 경보 하나의 변환을 보고 판단한다 (contracts/admin-sync.md 3절, research 4절).
	 * <ul>
	 * <li>{@code CORRECT}: 출처를 검증됨으로 바꾸고 확인한 관리자·시각을 남긴다. 그 출처의 진행 중 {@code PENDING_REVIEW} 경보는
	 * {@code expires_at} 전이면 {@code PUBLIC}, 지났으면 {@code HIDDEN_EXPIRED}가 된다.</li>
	 * <li>{@code WRONG}: 출처를 미검증({@code MAPPING_WRONG})으로 두고 경보는 그대로 둔다.</li>
	 * </ul>
	 * 변환을 마친 결과만 확인한다(FR-010, T062). 착의 추출이 끝나지 않은 경보로는 {@code CORRECT}를 받지 않는다. 추출 실패는 착의
	 * 미상으로 끝난 변환이라 받는다.
	 * @throws BusinessException {@code ALERT_NOT_FOUND}(경보 없음 또는 다른 출처), {@code SOURCE_ALREADY_VERIFIED},
	 * {@code EXTRACTION_PENDING}
	 */
	public SourceState verify(AlertSource source, long alertId, VerificationResult result, long adminId) {
		SourceState state = this.repository.findByIdForUpdate(source)
			.orElseThrow(() -> new IllegalStateException("출처 상태 행이 없다: " + source));
		Alert alert = this.alertRepository.findById(alertId)
			.filter((a) -> a.getSource() == source)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
		if (state.isVerified()) {
			throw new BusinessException(ErrorCode.SOURCE_ALREADY_VERIFIED);
		}
		OffsetDateTime now = OffsetDateTime.now(this.clock);
		if (result == VerificationResult.CORRECT && isExtractionPending(alert)) {
			throw new BusinessException(ErrorCode.EXTRACTION_PENDING);
		}
		if (result == VerificationResult.WRONG) {
			state.markUnverified(UnverifiedReason.MAPPING_WRONG);
			log.info("source verify source={} alertId={} result={}", source, alert.getId(), result);
			return state;
		}
		state.markVerified(adminId, now);
		int expired = this.alertRepository.hidePendingExpired(source, now);
		int published = this.alertRepository.publishPending(source);
		log.info("source verify source={} alertId={} result={} published={} expired={}", source, alert.getId(),
				result, published, expired);
		return state;
	}

	private static boolean isExtractionPending(Alert alert) {
		MissingPerson person = alert.getMissingPerson();
		Appearance appearance = (person != null) ? person.getAppearance() : null;
		return appearance != null && appearance.getExtractStatus() == ExtractStatus.PENDING;
	}

	/**
	 * 미검증 출처의 다음 사유.
	 * <ul>
	 * <li>관리자가 남긴 {@code MAPPING_WRONG}은 호출 결과로 바꾸지 않는다.</li>
	 * <li>키 없음 → {@code KEY_PENDING}</li>
	 * <li>HTTP 401·403 → {@code KEY_INVALID}</li>
	 * <li>하루 호출 한도 초과({@code RATE_LIMITED})는 출처 고장이 아니라서 {@code SOURCE_DOWN}으로 올리지 않는다(T064).</li>
	 * <li>그 밖의 장애(HTTP 오류, 시간 초과, 해석 실패)는 연속 {@value #SOURCE_DOWN_AFTER}회째부터 {@code SOURCE_DOWN}. 그
	 * 전에는 사유를 그대로 두되, 키가 생겨 호출한 것이므로 {@code KEY_PENDING}은 {@code NO_DATA_YET}으로 돌린다.</li>
	 * <li>정상 호출이면 키·장애 사유를 {@code NO_DATA_YET}(관리자 확인 대기)으로 돌린다.</li>
	 * </ul>
	 * @param consecutiveFailures 이번 결과를 반영한 뒤의 연속 실패 횟수
	 */
	static UnverifiedReason nextReason(UnverifiedReason current, SyncResult result, String sourceCode,
			int consecutiveFailures) {
		if (current == UnverifiedReason.MAPPING_WRONG) {
			return current;
		}
		if (result == SyncResult.SKIPPED_NO_KEY) {
			return UnverifiedReason.KEY_PENDING;
		}
		if (result == SyncResult.HTTP_ERROR && ("401".equals(sourceCode) || "403".equals(sourceCode))) {
			return UnverifiedReason.KEY_INVALID;
		}
		if (result.isFailure()) {
			if (result != SyncResult.RATE_LIMITED && consecutiveFailures >= SOURCE_DOWN_AFTER) {
				return UnverifiedReason.SOURCE_DOWN;
			}
			return (current == null || current == UnverifiedReason.KEY_PENDING) ? UnverifiedReason.NO_DATA_YET
					: current;
		}
		return UnverifiedReason.NO_DATA_YET;
	}

}
