package com.ondongne.alert.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AppearanceExtractor;
import com.ondongne.alert.domain.AppearanceValidator;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.ValidatedAppearance;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.common.config.AsyncConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 발령이 저장된 뒤 착의를 추출하고 원문과 대조해 저장한다 (FR-007~FR-010, FR-021). 추출이 실패해도 발령은 그대로다.
 *
 * <p>로그에는 경보 번호, 상태, 소요 시간, 모델만 남긴다 (research 1-8).
 */
@Service
public class AppearanceExtractionService {

	private static final Logger log = LoggerFactory.getLogger(AppearanceExtractionService.class);

	private final AlertRepository alertRepository;

	private final AppearanceRepository appearanceRepository;

	private final AppearanceExtractor extractor;

	private final AppearanceValidator validator;

	private final TransactionTemplate newTransaction;

	private final Clock clock;

	public AppearanceExtractionService(AlertRepository alertRepository, AppearanceRepository appearanceRepository,
			AppearanceExtractor extractor, AppearanceValidator validator,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.alertRepository = alertRepository;
		this.appearanceRepository = appearanceRepository;
		this.extractor = extractor;
		this.validator = validator;
		this.clock = clock;
		// 요청 스레드에서 돌 때(대기열 초과)도 이미 커밋된 발령 트랜잭션에 섞이지 않게 새로 연다
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Async(AsyncConfig.EXTRACTION_EXECUTOR)
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onAlertIssued(AlertIssuedEvent event) {
		long alertId = event.alertId();
		long started = System.nanoTime();
		// 언어 모델을 기다리는 동안 DB 연결을 잡고 있지 않는다
		ValidatedAppearance result = extractSafely(alertId);
		Integer updated = this.newTransaction.execute((status) -> {
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			return (result != null)
					? this.appearanceRepository.completeIfPending(alertId, result, this.extractor.model(), now)
					: this.appearanceRepository.failIfPending(alertId, this.extractor.model(), now);
		});
		String outcome = (updated == null || updated == 0) ? "discarded"
				: ((result != null) ? ExtractStatus.SUCCESS : ExtractStatus.FAILED).name();
		log.info("appearance extraction alertId={} status={} elapsedMs={} model={}", alertId, outcome,
				(System.nanoTime() - started) / 1_000_000, this.extractor.model());
	}

	/** 추출과 원문 대조. 어떤 이유로든 실패하면 {@code null}이라 착의가 PENDING에 멈추지 않는다. */
	private ValidatedAppearance extractSafely(long alertId) {
		try {
			String raw = this.newTransaction.execute((status) -> this.alertRepository.findById(alertId)
				.filter((alert) -> alert.getStatus() == AlertStatus.ACTIVE)
				.map(Alert::getRawMessage)
				.orElse(null));
			return Optional.ofNullable(raw)
				.flatMap(this.extractor::extract)
				.map((extracted) -> this.validator.validate(raw, extracted))
				.orElse(null);
		}
		catch (RuntimeException ex) {
			log.warn("appearance extraction error alertId={} type={}", alertId, ex.getClass().getName());
			return null;
		}
	}

}
