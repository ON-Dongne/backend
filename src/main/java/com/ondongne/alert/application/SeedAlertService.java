package com.ondongne.alert.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AppMeta;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.AppearanceValidator;
import com.ondongne.alert.domain.ExtractedAppearance;
import com.ondongne.alert.domain.Gender;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppMetaRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.alert.infra.MissingPersonRepository;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시드 TEST 경보를 만든다 (FR-006, FR-006a, research 2-4). 내용은 {@code seed/test-alert.json} 하나에서 읽어, 서버
 * 첫 실행과 관리자의 "시드 경보 다시 만들기"가 같은 경보를 만든다.
 *
 * <p>착의는 언어 모델을 부르지 않고 파일의 값을 쓰되, 원문 대조({@link AppearanceValidator})는 똑같이 거친다.
 */
@Service
public class SeedAlertService {

	static final String SEED_FILE = "seed/test-alert.json";

	/** 시드 착의의 data-model.md {@code appearances.model} 값. 언어 모델이 만든 값이 아님을 나타낸다. */
	static final String SEED_MODEL = "seed";

	private final AlertRepository alertRepository;

	private final MissingPersonRepository missingPersonRepository;

	private final AppearanceRepository appearanceRepository;

	private final AppMetaRepository appMetaRepository;

	private final LocalPhotoStorage photoStorage;

	private final AppearanceValidator validator;

	private final Clock clock;

	private final SeedFile seed;

	private final BigDecimal seedLat;

	private final BigDecimal seedLng;

	public SeedAlertService(AlertRepository alertRepository, MissingPersonRepository missingPersonRepository,
			AppearanceRepository appearanceRepository, AppMetaRepository appMetaRepository,
			LocalPhotoStorage photoStorage, AppearanceValidator validator, Clock clock, @Value("${ondongne.seed.lat}") BigDecimal seedLat,
			@Value("${ondongne.seed.lng}") BigDecimal seedLng) {
		this.alertRepository = alertRepository;
		this.missingPersonRepository = missingPersonRepository;
		this.appearanceRepository = appearanceRepository;
		this.appMetaRepository = appMetaRepository;
		this.photoStorage = photoStorage;
		this.validator = validator;
		this.clock = clock;
		this.seed = readSeedFile();
		this.seedLat = coordinate(seedLat, 90);
		this.seedLng = coordinate(seedLng, 180);
	}

	/**
	 * 진행 중인 시드 경보 한 건을 새 번호로 만든다(data-model.md {@code alerts.is_seed} = {@code true},
	 * {@code alerts.source} = {@code TEST}). 진행 중인 시드가 이미 있는지는 부르는 쪽이 확인한다.
	 * @return 새 경보 번호
	 */
	@Transactional
	public Long createSeed() {
		ActiveSeed active = this.seed.active();
		OffsetDateTime now = OffsetDateTime.now(this.clock);

		Alert alert = this.alertRepository.save(Alert.issueTest(true, active.regionName(), active.lastSeenAddr(),
				this.seedLat, this.seedLng, active.rawMessage(), now, null));

		SeedPerson info = active.person();
		MissingPerson person = MissingPerson.of(alert, now.minusMinutes(active.missingMinutesBeforeIssue()),
				info.nameMasked(), info.gender(), info.age());
		person.attachPhoto(this.photoStorage.store(alert.getId(), readPhoto(active.photo()), "png"));
		this.missingPersonRepository.save(person);

		Appearance appearance = Appearance.pending(person);
		appearance.applySuccess(this.validator.validate(active.rawMessage(), active.appearance()), SEED_MODEL, now);
		this.appearanceRepository.save(appearance);

		return alert.getId();
	}

	/**
	 * 같은 내용의 시드 경보를 새 번호로 다시 만든다(FR-006a). 해제된 이전 시드는 건드리지 않는다. 버튼을 연달아 눌러도 두 건이
	 * 생기지 않게 시드 표시 행을 잠그고 확인한다.
	 * @throws BusinessException 진행 중인 시드가 있으면 {@code SEED_ALREADY_ACTIVE}
	 */
	@Transactional
	public Alert recreate() {
		this.appMetaRepository.findForUpdate(AppMeta.SEED_INITIALIZED);
		if (this.alertRepository.existsBySeedTrueAndStatus(AlertStatus.ACTIVE)) {
			throw new BusinessException(ErrorCode.SEED_ALREADY_ACTIVE);
		}
		return this.alertRepository.findById(createSeed()).orElseThrow();
	}

	/**
	 * 해제 상태로만 남은 TEST 경보 한 건을 만든다. 실종자·착의 행이 없는, 파기 뒤 모습이다(US1 독립 테스트, T-2).
	 * @return 새 경보 번호
	 */
	@Transactional
	public Long createReleasedSeed() {
		ReleasedSeed released = this.seed.released();
		OffsetDateTime now = OffsetDateTime.now(this.clock);

		Alert alert = Alert.issueTest(true, released.regionName(), released.lastSeenAddr(), this.seedLat,
				this.seedLng, released.rawMessage(), now.minus(Duration.ofHours(released.issuedHoursAgo())), null);
		alert.release(now.minus(Duration.ofHours(released.releasedHoursAgo())));
		return this.alertRepository.save(alert).getId();
	}

	private static BigDecimal coordinate(BigDecimal value, int limit) {
		if (value.abs().compareTo(BigDecimal.valueOf(limit)) > 0) {
			throw new IllegalStateException("seed coordinate out of range");
		}
		return value.setScale(6, RoundingMode.HALF_UP);
	}

	private static SeedFile readSeedFile() {
		try (InputStream in = new ClassPathResource(SEED_FILE).getInputStream()) {
			return JsonMapper.builder().build().readValue(in, SeedFile.class);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("seed file load failed", ex);
		}
	}

	private static byte[] readPhoto(String resource) {
		try (InputStream in = new ClassPathResource(resource).getInputStream()) {
			return in.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("seed photo load failed", ex);
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record SeedFile(ActiveSeed active, ReleasedSeed released) {
	}

	record ActiveSeed(String regionName, String lastSeenAddr, String rawMessage, long missingMinutesBeforeIssue,
			SeedPerson person, ExtractedAppearance appearance, String photo) {
	}

	record SeedPerson(String nameMasked, Gender gender, Integer age) {
	}

	record ReleasedSeed(String regionName, String lastSeenAddr, String rawMessage, long issuedHoursAgo,
			long releasedHoursAgo) {
	}

}
