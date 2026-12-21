package com.ondongne.alert.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.OffsetDateTime;

import com.ondongne.alert.api.dto.MockAlertRequest;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.domain.PhotoFormat;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppearanceRepository;
import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.alert.infra.MissingPersonRepository;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse.Reason;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 모의 경보 발령 (FR-001, FR-004). 경보·실종자·착의(PENDING)를 한 트랜잭션에 저장하고 {@link AlertIssuedEvent}를
 * 낸다. 시민에게 알림을 보내지 않는다(FR-005).
 */
@Service
public class MockAlertService {

	/** data-model.md {@code alerts.region_name} 길이. */
	private static final int REGION_NAME_MAX = 100;

	private final AlertRepository alertRepository;

	private final MissingPersonRepository missingPersonRepository;

	private final AppearanceRepository appearanceRepository;

	private final LocalPhotoStorage photoStorage;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	public MockAlertService(AlertRepository alertRepository, MissingPersonRepository missingPersonRepository,
			AppearanceRepository appearanceRepository, LocalPhotoStorage photoStorage,
			ApplicationEventPublisher events, Clock clock) {
		this.alertRepository = alertRepository;
		this.missingPersonRepository = missingPersonRepository;
		this.appearanceRepository = appearanceRepository;
		this.photoStorage = photoStorage;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * @param photo 선택. 없거나 비어 있으면 사진 없이 발령한다
	 * @param issuedBy 발령한 관리자 사용자 ID
	 */
	@Transactional
	public Alert issue(MockAlertRequest request, MultipartFile photo, Long issuedBy) {
		Photo checked = checkPhoto(photo);
		String addr = request.lastSeenAddr().strip();

		// 요청에 지역 이름이 따로 없어 장소 설명을 쓴다(data-model.md region_name)
		Alert alert = this.alertRepository.save(Alert.issueTest(false,
				addr.substring(0, Math.min(addr.length(), REGION_NAME_MAX)), addr, scaled(request.lastSeenLat()),
				scaled(request.lastSeenLng()), request.rawMessage(), OffsetDateTime.now(this.clock), issuedBy));

		MockAlertRequest.Person info = request.personOrUnknown();
		MissingPerson person = this.missingPersonRepository
			.save(MissingPerson.of(alert, request.missingAt(), info.nameMasked(), info.gender(), info.age()));
		this.appearanceRepository.save(Appearance.pending(person));

		// DB 저장이 실패하면 사진 파일이 남지 않도록 마지막에 쓴다
		if (checked != null) {
			person.attachPhoto(
					this.photoStorage.store(alert.getId(), checked.content(), checked.format().extension()));
		}
		this.events.publishEvent(new AlertIssuedEvent(alert.getId()));
		return alert;
	}

	private static BigDecimal scaled(BigDecimal coordinate) {
		return coordinate.setScale(6, RoundingMode.HALF_UP);
	}

	/** 파일 이름이나 브라우저가 보낸 형식을 믿지 않고 내용의 첫 바이트로 판정한다. */
	private static Photo checkPhoto(MultipartFile photo) {
		if (photo == null || photo.isEmpty()) {
			return null;
		}
		try {
			byte[] content = photo.getBytes();
			PhotoFormat format = PhotoFormat.detect(content)
				.orElseThrow(() -> BusinessException.invalidField("photo", Reason.UNSUPPORTED_TYPE));
			return new Photo(content, format);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("photo read failed", ex);
		}
	}

	private record Photo(byte[] content, PhotoFormat format) {
	}

}
