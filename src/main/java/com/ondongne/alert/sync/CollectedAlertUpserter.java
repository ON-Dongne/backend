package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.ondongne.alert.application.AlertIssuedEvent;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.alert.infra.MissingPersonRepository;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.sync.infra.DisasterSmsClient.DisasterSmsMessage;
import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.alert.sync.infra.PhotoFetcher;
import com.ondongne.alert.sync.infra.Safe182Client.Safe182Person;
import com.ondongne.common.config.TimeConfig;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 수집한 실종경보를 출처 안 유일 키(data-model.md {@code alerts.msg_sn}, {@code alerts.safe182_id})로 새로 만들거나 고친다
 * (research 1-5, FR-004·005·007). 건마다 새 트랜잭션을 열어 한 건의 실패가 다른 건을 막지 않는다.
 * <ul>
 * <li>새 경보의 {@code visibility}는 출처가 검증됐으면 {@code PUBLIC}, 아니면 {@code PENDING_REVIEW}다</li>
 * <li>해제된 경보는 다시 살리지 않는다. 기존 행은 {@code status = ACTIVE} 조건을 단 갱신으로만 고친다(FR-020)</li>
 * <li>새 경보마다 다른 출처 경보와 다섯 가지가 모두 같으면 사건으로 묶는다({@link IncidentLinker})</li>
 * <li>유일 키나 원문이 없는 건은 등록하지 않는다({@code skipped_invalid_count})</li>
 * <li>새 경보마다 001 착의 추출을 한 번 부른다({@link AlertIssuedEvent})</li>
 * <li>새 경보와 좌표가 {@code NONE}인 진행 중 경보는 트랜잭션 밖에서 {@link KakaoGeocoder}로 좌표를 찾는다(FR-013~015).
 * 기존 경보는 {@code NONE}일 때만 채우고 이미 있는 좌표는 바꾸지 않는다</li>
 * </ul>
 * 실명은 {@link NameMasker}로 가린 값만 저장하고, 원문·실명·사진은 로그에 남기지 않는다.
 */
@Component
public class CollectedAlertUpserter {

	/** data-model.md {@code alerts.raw_message}로 넣는 원문 길이. */
	static final int RAW_MAX = 1000;

	/** data-model.md {@code alerts.region_name} 길이. */
	static final int REGION_MAX = 100;

	/** data-model.md {@code alerts.last_seen_addr} 길이. */
	static final int ADDR_MAX = 200;

	/** 두 출처 모두 표시 기한 필드가 없어 7일로 둔다(research 3-4). */
	static final int DISPLAY_DAYS = 7;

	private final AlertRepository alertRepository;

	private final MissingPersonRepository missingPersonRepository;

	private final AppearanceRepository appearanceRepository;

	private final PhotoFetcher photoFetcher;

	private final ApplicationEventPublisher events;

	private final IncidentLinker incidentLinker;

	private final KakaoGeocoder geocoder;

	private final TransactionTemplate newTransaction;

	private final Clock clock;

	public CollectedAlertUpserter(AlertRepository alertRepository, MissingPersonRepository missingPersonRepository,
			AppearanceRepository appearanceRepository, PhotoFetcher photoFetcher, ApplicationEventPublisher events,
			IncidentLinker incidentLinker, KakaoGeocoder geocoder, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.alertRepository = alertRepository;
		this.missingPersonRepository = missingPersonRepository;
		this.appearanceRepository = appearanceRepository;
		this.photoFetcher = photoFetcher;
		this.events = events;
		this.incidentLinker = incidentLinker;
		this.geocoder = geocoder;
		this.clock = clock;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/** 긴급재난문자 한 건. 실종경보 가려내기를 이미 통과한 문자다. */
	public Outcome upsertDisasterSms(DisasterSmsMessage message, boolean sourceVerified) {
		if (message.sn() == null || message.content() == null || message.createdAt() == null) {
			return Outcome.SKIPPED_INVALID;
		}
		// 문자에는 장소 칸이 없어 새 경보는 발송 지역으로 찾는다(대략 위치). 장소는 착의 추출이 나중에 채운다
		Alert.Coordinates location = locate(
				this.alertRepository.findBySourceAndMsgSn(AlertSource.DISASTER_SMS, message.sn()), true, null,
				message.region());
		return this.newTransaction.execute((status) -> {
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			Optional<Alert> existing = this.alertRepository.findBySourceAndMsgSn(AlertSource.DISASTER_SMS,
					message.sn());
			if (existing.isPresent()) {
				return touchAndLocate(existing.get(), now, location);
			}
			Alert alert = this.alertRepository.save(Alert.collected(AlertSource.DISASTER_SMS, message.sn(),
					sourceVerified, cut(message.region(), REGION_MAX), null, location,
					cut(message.content(), RAW_MAX), message.createdAt(), now,
					message.createdAt().plusDays(DISPLAY_DAYS)));
			// 문자에는 실종 일시·이름·성별·나이 칸이 없다. 이름·성별·나이·장소는 착의 추출이 원문 대조를 거쳐 채운다(T024)
			MissingPerson person = this.missingPersonRepository.save(MissingPerson.of(alert, null, null, null, null));
			this.appearanceRepository.save(Appearance.pending(person));
			this.incidentLinker.linkIfMatching(alert, person);
			this.events.publishEvent(new AlertIssuedEvent(alert.getId()));
			return Outcome.CREATED;
		});
	}

	/**
	 * 안전Dream 한 건.
	 * @param mayCreate 발생 7일 이내라 새로 등록해도 되는지(FR-002a). 아니면 이미 등록된 경보만 고친다
	 */
	public Outcome upsertSafe182(Safe182Person person, boolean sourceVerified, boolean mayCreate) {
		if (person.id() == null || person.occurredOn() == null) {
			return Outcome.SKIPPED_INVALID;
		}
		Alert.Coordinates location = locate(
				this.alertRepository.findBySourceAndSafe182Id(AlertSource.SAFE182, person.id()), mayCreate,
				person.address(), person.address());
		return this.newTransaction.execute((status) -> {
			OffsetDateTime now = OffsetDateTime.now(this.clock);
			Optional<Alert> existing = this.alertRepository.findBySourceAndSafe182Id(AlertSource.SAFE182, person.id());
			if (existing.isPresent()) {
				Outcome outcome = touchAndLocate(existing.get(), now, location);
				if (outcome == Outcome.UPDATED) {
					retryPhoto(existing.get(), person);
				}
				return outcome;
			}
			if (!mayCreate) {
				return Outcome.OUT_OF_RANGE;
			}
			OffsetDateTime missingAt = person.occurredOn().atStartOfDay(TimeConfig.KST).toOffsetDateTime();
			String nameMasked = NameMasker.mask(person.name());
			Alert alert = this.alertRepository.save(Alert.collected(AlertSource.SAFE182, person.id(), sourceVerified,
					cut(person.address(), REGION_MAX), cut(person.address(), ADDR_MAX), location,
					cut(rawMessage(person, nameMasked), RAW_MAX), now, now, missingAt.plusDays(DISPLAY_DAYS)));
			MissingPerson saved = this.missingPersonRepository
				.save(MissingPerson.of(alert, missingAt, nameMasked, person.gender(), person.age()));
			this.appearanceRepository.save(Appearance.pending(saved));
			this.photoFetcher.store(alert.getId(), person.photoBase64()).ifPresent(saved::attachPhoto);
			this.incidentLinker.linkIfMatching(alert, saved);
			this.events.publishEvent(new AlertIssuedEvent(alert.getId()));
			return Outcome.CREATED;
		});
	}

	/**
	 * 진행 중인 행만 확인 시각을 고친다(T034, FR-020). 조건을 단 갱신이라 읽은 뒤 다른 기능이 해제해도 되살리지 않고, 해제된 경보는
	 * {@code skipped_released_count}로 센다.
	 */
	private Outcome touch(Alert alert, OffsetDateTime now) {
		if (!alert.isActive() || this.alertRepository.touchIfActive(alert.getId(), now) == 0) {
			return Outcome.SKIPPED_RELEASED;
		}
		return Outcome.UPDATED;
	}

	/**
	 * 트랜잭션 밖에서 좌표를 찾는다. 카카오 호출(최대 연결 3초·응답 5초)이 DB 연결을 붙잡지 않게 한다.
	 * <ul>
	 * <li>새 경보: 장소 → 발송 지역 순으로 찾는다. 등록하지 않을 건({@code mayCreate} 거짓)은 부르지 않는다</li>
	 * <li>기존 경보: 진행 중이고 {@code NONE}일 때만 저장된 장소·지역으로 다시 찾는다(지난 호출 실패 복구)</li>
	 * </ul>
	 */
	private Alert.Coordinates locate(Optional<Alert> known, boolean mayCreate, String place, String region) {
		if (known.isEmpty()) {
			return mayCreate ? this.geocoder.locate(cut(place, ADDR_MAX), cut(region, REGION_MAX))
					: Alert.Coordinates.none();
		}
		Alert alert = known.get();
		if (!alert.isActive() || alert.getCoordPrecision() != CoordPrecision.NONE) {
			return Alert.Coordinates.none();
		}
		return this.geocoder.locate(alert.getLastSeenAddr(), alert.getRegionName());
	}

	/** 확인 시각을 고치고, 좌표가 없던 경보면 찾은 좌표를 채운다. 해제된 경보는 아무것도 바꾸지 않는다. */
	private Outcome touchAndLocate(Alert alert, OffsetDateTime now, Alert.Coordinates location) {
		Outcome outcome = touch(alert, now);
		if (outcome == Outcome.UPDATED && location.precision() != CoordPrecision.NONE) {
			this.alertRepository.fillCoordinatesIfNone(alert.getId(), location.lat(), location.lng(),
					location.precision());
		}
		return outcome;
	}

	/** 지난번에 사진을 못 받았으면 다시 확인한다(research 2-1). */
	private void retryPhoto(Alert alert, Safe182Person person) {
		MissingPerson saved = alert.getMissingPerson();
		if (saved != null && saved.getPhotoPath() == null) {
			this.photoFetcher.store(alert.getId(), person.photoBase64()).ifPresent(saved::attachPhoto);
		}
	}

	/**
	 * 안전Dream은 문장 원문이 없어 필드로 원문을 만든다(research 2-4). 실명 대신 가린 이름만 넣는다.
	 */
	static String rawMessage(Safe182Person person, String nameMasked) {
		StringBuilder raw = new StringBuilder("[안전Dream] ");
		raw.append((nameMasked != null) ? nameMasked : "이름 미상");
		StringBuilder info = new StringBuilder();
		if (person.gender() != null) {
			info.append(person.gender() == com.ondongne.alert.domain.Gender.M ? "남" : "여");
		}
		if (person.age() != null) {
			info.append(info.isEmpty() ? "" : ", ").append(person.age()).append("세");
		}
		if (!info.isEmpty()) {
			raw.append('(').append(info).append(')');
		}
		raw.append(", ").append(person.occurredOn()).append(' ');
		raw.append((person.address() != null) ? person.address() : "장소 미상").append("에서 실종.");
		if (person.clothing() != null) {
			raw.append(" 착의: ").append(person.clothing()).append('.');
		}
		if (person.features() != null) {
			raw.append(" 특징: ").append(person.features()).append('.');
		}
		return raw.toString();
	}

	private static String cut(String value, int max) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return (trimmed.length() <= max) ? trimmed : trimmed.substring(0, max);
	}

	/** 한 건 처리 결과. 호출 기록 건수(data-model.md {@code sync_calls})로 센다. */
	public enum Outcome {

		CREATED, UPDATED, SKIPPED_RELEASED, SKIPPED_INVALID,
		/** 등록 범위(발생 7일) 밖이고 아직 등록되지 않은 안전Dream 건. 세지 않는다. */
		OUT_OF_RANGE

	}

}
