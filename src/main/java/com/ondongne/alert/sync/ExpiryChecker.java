package com.ondongne.alert.sync;

import java.time.OffsetDateTime;

import com.ondongne.alert.infra.AlertRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 표시 기한 만료 (tasks T036, data-model.md {@code alerts.expires_at}, research 3-4, FR-016·018). 수집 주기마다
 * {@link SyncScheduler}가 부른다. 기한이 지난 진행 중 {@code PUBLIC}·{@code HIDDEN_MISSING} 경보를 {@code HIDDEN_EXPIRED}로
 * 바꾼다. 해제·파기는 하지 않는다(FR-017). 두 출처 모두 기한은 7일이고, TEST 경보는 기한이 비어 있어 대상이 아니다.
 * {@code PENDING_REVIEW}는 출처 검증 때 기한을 보고 바뀐다.
 */
@Component
public class ExpiryChecker {

	private static final Logger log = LoggerFactory.getLogger(ExpiryChecker.class);

	private final AlertRepository alertRepository;

	public ExpiryChecker(AlertRepository alertRepository) {
		this.alertRepository = alertRepository;
	}

	/** @return {@code HIDDEN_EXPIRED}로 바꾼 건수 */
	@Transactional
	public int hideExpired(OffsetDateTime now) {
		int hidden = this.alertRepository.hideExpired(now);
		if (hidden > 0) {
			log.info("alert expiry hidden={}", hidden);
		}
		return hidden;
	}

}
