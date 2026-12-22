package com.ondongne.alert.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AppearanceExtractor;
import com.ondongne.alert.domain.AppearanceValidator;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.domain.ValidatedAppearance;
import com.ondongne.alert.domain.ValidatedPerson;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.common.config.AsyncConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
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
 *
 * <p>결과 저장 트랜잭션은 경보 행을 {@code FOR UPDATE}로 다시 읽는다. 이미 해제됐으면 착의, 실종자 항목, 목격 장소를 쓰지 않고
 * 좌표 다시 찾기도 알리지 않으며 {@code skipped_released}로 남긴다(005 research 5, FR-015).
 */
@Service
public class AppearanceExtractionService {

	private static final Logger log = LoggerFactory.getLogger(AppearanceExtractionService.class);

	/** 저장 트랜잭션에서 경보가 이미 해제돼 있어 아무것도 쓰지 않았다는 표시(005 research 5). */
	private static final int SKIPPED_RELEASED = -1;

	private final AlertRepository alertRepository;

	private final AppearanceRepository appearanceRepository;

	private final AppearanceExtractor extractor;

	private final AppearanceValidator validator;

	private final TransactionTemplate newTransaction;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	public AppearanceExtractionService(AlertRepository alertRepository, AppearanceRepository appearanceRepository,
			AppearanceExtractor extractor, AppearanceValidator validator,
			PlatformTransactionManager transactionManager, ApplicationEventPublisher events, Clock clock) {
		this.alertRepository = alertRepository;
		this.events = events;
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
		Extraction extraction = extractSafely(alertId);
		ValidatedAppearance result = (extraction != null) ? extraction.appearance() : null;
		Integer updated = this.newTransaction.execute((status) -> {
			// 005 research 5: 해제 확정과 같은 경보 행을 잠가 순서를 정한다. 해제가 먼저 커밋됐으면 아무것도 쓰지 않는다
			Alert alert = this.alertRepository.findByIdForUpdate(alertId).orElse(null);
			if (alert == null) {
				return 0;
			}
			if (alert.getStatus() == AlertStatus.RELEASED) {
				return SKIPPED_RELEASED;
			}
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			int rows = (result != null)
					? this.appearanceRepository.completeIfPending(alertId, result, this.extractor.model(), now)
					: this.appearanceRepository.failIfPending(alertId, this.extractor.model(), now);
			if (rows > 0 && extraction != null && extraction.person() != null) {
				fillPerson(alert, extraction.person());
			}
			return rows;
		});
		String outcome;
		if (updated != null && updated == SKIPPED_RELEASED) {
			outcome = "skipped_released";
		}
		else if (updated == null || updated == 0) {
			outcome = "discarded";
		}
		else {
			outcome = ((result != null) ? ExtractStatus.SUCCESS : ExtractStatus.FAILED).name();
		}
		log.info("appearance extraction alertId={} status={} elapsedMs={} model={}", alertId, outcome,
				(System.nanoTime() - started) / 1_000_000, this.extractor.model());
	}

	/**
	 * 추출과 원문 대조. 어떤 이유로든 실패하면 {@code null}이라 착의가 PENDING에 멈추지 않는다. 003 수집 경보는 장소·가린
	 * 이름·성별·나이도 뽑아 대조하고, 지운 항목 이름을 착의의 {@code rejected_fields}에 더한다(003
	 * contracts/appearance-extraction-delta.md). TEST 모의 발령은 001과 같이 착의만 뽑는다.
	 */
	private Extraction extractSafely(long alertId) {
		try {
			Alert alert = this.newTransaction.execute((status) -> this.alertRepository.findById(alertId)
				.filter((found) -> found.getStatus() == AlertStatus.ACTIVE)
				.orElse(null));
			if (alert == null) {
				return null;
			}
			String raw = alert.getRawMessage();
			if (alert.getSource() == AlertSource.TEST) {
				return this.extractor.extract(raw)
					.map((extracted) -> new Extraction(this.validator.validate(raw, extracted), null))
					.orElse(null);
			}
			return this.extractor.extractWithPerson(raw).map((extracted) -> {
				ValidatedAppearance appearance = this.validator.validate(raw, extracted);
				ValidatedPerson person = this.validator.validatePerson(raw, extracted);
				return new Extraction(withRejected(appearance, person.rejectedFields()), person);
			}).orElse(null);
		}
		catch (RuntimeException ex) {
			log.warn("appearance extraction error alertId={} type={}", alertId, ex.getClass().getName());
			return null;
		}
	}

	/**
	 * 비어 있는 실종자 항목과 장소만 채운다(003 contracts/appearance-extraction-delta.md 3절). 안전Dream 출처 값은 덮어쓰지
	 * 않는다. 이름은 가린 값이다. 대략 위치 경보에 장소를 넣었으면 그 장소로 좌표를 다시 찾게 알린다(003 T061).
	 */
	private void fillPerson(Alert alert, ValidatedPerson person) {
		if (alert.fillLastSeenAddr(person.lastSeenPlace()) && alert.getCoordPrecision() == CoordPrecision.REGION) {
			this.events.publishEvent(new LastSeenPlaceFilledEvent(alert.getId(), alert.getLastSeenAddr()));
		}
		MissingPerson missingPerson = alert.getMissingPerson();
		if (missingPerson != null) {
			missingPerson.fillUnknown(person.nameMasked(), person.gender(), person.age());
		}
	}

	private static ValidatedAppearance withRejected(ValidatedAppearance a, List<String> more) {
		if (more.isEmpty()) {
			return a;
		}
		List<String> rejected = new ArrayList<>(a.rejectedFields());
		rejected.addAll(more);
		return new ValidatedAppearance(a.heightCm(), a.bodyTypeText(), a.bodyTypeLevel(), a.top(), a.topColorKey(),
				a.bottom(), a.bottomColorKey(), a.shoes(), a.shoesColorKey(), a.features(), rejected);
	}

	/** 대조를 거친 착의와, 수집 경보면 실종자 기본 정보. */
	private record Extraction(ValidatedAppearance appearance, ValidatedPerson person) {
	}

}
