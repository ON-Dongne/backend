package com.ondongne.alert.application;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.AppMeta;
import com.ondongne.alert.infra.AppMetaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 서버 첫 실행 때만 시드를 만든다 (FR-006). data-model.md {@code app_meta.meta_key} {@code seed.initialized}가 있으면
 * 아무것도 하지 않으므로, 재시작하거나 시드가 해제된 뒤에도 저절로 다시 생기지 않는다. 다시 만들기는 관리자 버튼으로만
 * 한다(FR-006a).
 */
@Component
public class SeedInitializer implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(SeedInitializer.class);

	private final SeedAlertService seedAlertService;

	private final AppMetaRepository appMetaRepository;

	private final TransactionTemplate transactionTemplate;

	private final Clock clock;

	public SeedInitializer(SeedAlertService seedAlertService, AppMetaRepository appMetaRepository,
			TransactionTemplate transactionTemplate, Clock clock) {
		this.seedAlertService = seedAlertService;
		this.appMetaRepository = appMetaRepository;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	@Override
	public void run(ApplicationArguments args) {
		this.transactionTemplate.executeWithoutResult((status) -> {
			if (this.appMetaRepository.existsById(AppMeta.SEED_INITIALIZED)) {
				return;
			}
			Long activeId = this.seedAlertService.createSeed();
			Long releasedId = this.seedAlertService.createReleasedSeed();
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			this.appMetaRepository.save(new AppMeta(AppMeta.SEED_INITIALIZED, now.toString(), now));
			log.info("seed initialized activeAlertId={} releasedAlertId={}", activeId, releasedId);
		});
	}

}
