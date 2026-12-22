package com.ondongne.alert.sync;

import java.time.OffsetDateTime;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.domain.UnverifiedReason;
import com.ondongne.alert.infra.SourceStateRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 출처별 검증·호출 상태 (data-model.md {@code source_states}, research 1-2). 마지막 호출·성공 시각, 연속 실패 횟수, 미검증 사유를
 * 호출 결과에 맞춰 고친다. 검증 확인(관리자 "변환 맞음")은 관제 화면 작업에서 더한다.
 */
@Service
@Transactional
public class SourceStateService {

	private final SourceStateRepository repository;

	public SourceStateService(SourceStateRepository repository) {
		this.repository = repository;
	}

	@Transactional(readOnly = true)
	public SourceState get(AlertSource source) {
		return this.repository.findById(source)
			.orElseThrow(() -> new IllegalStateException("출처 상태 행이 없다: " + source));
	}

	@Transactional(readOnly = true)
	public boolean isVerified(AlertSource source) {
		return get(source).isVerified();
	}

	/**
	 * 호출 결과를 반영한다. 아직 검증되지 않은 출처는 결과에서 미검증 사유를 다시 정한다.
	 * <ul>
	 * <li>키 없음 → {@code KEY_PENDING}</li>
	 * <li>HTTP 401·403 → {@code KEY_INVALID}</li>
	 * <li>그 밖의 장애(HTTP 오류, 시간 초과, 해석 실패) → {@code SOURCE_DOWN}</li>
	 * <li>정상 호출이면 키·장애 사유를 {@code NO_DATA_YET}(관리자 확인 대기)로 돌린다. {@code MAPPING_WRONG}은 관리자만
	 * 바꾼다.</li>
	 * </ul>
	 * @param sourceCode 출처 결과 코드 또는 HTTP 상태. 없으면 {@code null}
	 */
	public SourceState recordCall(AlertSource source, SyncResult result, String sourceCode, OffsetDateTime calledAt) {
		SourceState state = get(source);
		state.recordCall(result, calledAt);
		if (!state.isVerified()) {
			UnverifiedReason next = nextReason(state.getUnverifiedReason(), result, sourceCode);
			if (next != state.getUnverifiedReason()) {
				state.markUnverified(next);
			}
		}
		return state;
	}

	static UnverifiedReason nextReason(UnverifiedReason current, SyncResult result, String sourceCode) {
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
			return UnverifiedReason.SOURCE_DOWN;
		}
		return UnverifiedReason.NO_DATA_YET;
	}

}
