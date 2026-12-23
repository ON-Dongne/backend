package com.ondongne.push.application;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.GeoDistance;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.domain.PushAlert;
import com.ondongne.push.domain.PushDevice;
import com.ondongne.push.infra.PushAlertRepository;
import com.ondongne.push.infra.PushDeliveryRepository;
import com.ondongne.push.infra.WebPushCrypto;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 지금 경보 상태를 보고 보낼 것을 정한다 (007 contracts/push-delivery.md 4장, research.md 6, 7장). 발령, 숨김, 해제 코드가
 * 알림을 부르지 않으므로 어느 길로 상태가 바뀌었든 여기서 찾는다.
 */
@Component
public class PushPlanner {

	private static final Duration ALERT_GIVE_UP = Duration.ofHours(1);

	private static final Duration FOLLOW_UP_GIVE_UP = Duration.ofDays(1);

	private static final double MAX_RADIUS_KM = 5;

	private static final double KM_PER_DEGREE = 111;

	private final AlertQueryService alertQueryService;

	private final PushAlertRepository alerts;

	private final PushDeliveryRepository deliveries;

	private final PushProperties properties;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final SecureRandom random = new SecureRandom();

	public PushPlanner(AlertQueryService alertQueryService, PushAlertRepository alerts,
			PushDeliveryRepository deliveries, PushProperties properties, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.alertQueryService = alertQueryService;
		this.alerts = alerts;
		this.deliveries = deliveries;
		this.properties = properties;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** 1. 보낸 기록이 있는 경보가 해제됐으면 해제 알림을 넣는다. 함께 해제된 묶인 경보는 휴대폰마다 하나만 남긴다. */
	public void planReleased() {
		Set<Long> done = new HashSet<>();
		for (Long alertId : this.deliveries.findAlertIdsNotReleased()) {
			Optional<OffsetDateTime> releasedAt = this.alertQueryService.findReleasedAt(alertId);
			if (releasedAt.isEmpty() || done.contains(alertId)) {
				continue;
			}
			List<Long> released = this.alertQueryService.findAlertIdsInSameIncident(alertId)
				.stream()
				.filter((id) -> this.alertQueryService.findReleasedAt(id).isPresent())
				.toList();
			this.transaction.executeWithoutResult((status) -> this.deliveries.markReleased(released, now(),
					releasedAt.get().plus(FOLLOW_UP_GIVE_UP)));
			done.addAll(released);
		}
	}

	/** 2. 실종자 정보를 담아 보낸 경보가 숨겨졌으면 정보 없는 문구를 넣는다. 해제된 경보는 1번이 맡는다. */
	public void planHidden() {
		for (Long alertId : this.deliveries.findAlertIdsHideable()) {
			if (!this.alertQueryService.isJoinable(alertId)
					&& this.alertQueryService.findReleasedAt(alertId).isEmpty()) {
				this.deliveries.markHidden(alertId, now(), now().plus(FOLLOW_UP_GIVE_UP));
			}
		}
	}

	/** 3. 새로 공개된 경보를 적고, 기다림이 끝난 것의 받을 휴대폰을 고른다. */
	public void planAlerts() {
		List<Alert> visible = this.alertQueryService.listPublicWithDetails();
		Map<Long, PushAlert> known = this.alerts.findAllById(visible.stream().map(Alert::getId).toList());
		for (Alert alert : visible) {
			PushAlert seen = known.get(alert.getId());
			if ((seen != null && seen.targetedAt() != null) || !this.alertQueryService.isJoinable(alert.getId())) {
				continue;
			}
			if (seen == null) {
				this.alerts.saveFirstSeen(alert.getId(), alert.getSource() == AlertSource.TEST, now());
				seen = this.alerts.findById(alert.getId()).orElseThrow();
			}
			if (ready(alert, seen)) {
				target(alert, seen);
			}
		}
	}

	private boolean ready(Alert alert, PushAlert seen) {
		OffsetDateTime now = now();
		if (alert.getCoordPrecision() == CoordPrecision.NONE) {
			return passed(seen.firstSeenAt(), this.properties.getLocationWait(), now);
		}
		if (passed(seen.firstSeenAt(), this.properties.getExtractWait(), now)) {
			return true;
		}
		MissingPerson person = alert.getMissingPerson();
		Appearance appearance = (person != null) ? person.getAppearance() : null;
		if (appearance != null && appearance.getExtractStatus() == ExtractStatus.PENDING) {
			return false;
		}
		if (alert.getCoordPrecision() == CoordPrecision.EXACT) {
			return true;
		}
		// 정리가 끝난 바로 뒤에 목격 장소로 위치가 정확해질 수 있어 잠깐 더 기다린다
		OffsetDateTime extractedAt = (appearance != null) ? appearance.getExtractedAt() : null;
		return passed((extractedAt != null) ? extractedAt : seen.firstSeenAt(), this.properties.getRegionWait(), now);
	}

	private static boolean passed(OffsetDateTime from, Duration wait, OffsetDateTime now) {
		return !now.isBefore(from.plus(wait));
	}

	/** 위치를 모르는 경보는 받을 휴대폰 없이 끝낸다. */
	private void target(Alert alert, PushAlert seen) {
		List<Long> incident = this.alertQueryService.findAlertIdsInSameIncident(alert.getId());
		this.transaction.executeWithoutResult((status) -> {
			OffsetDateTime now = now();
			if (alert.getCoordPrecision() != CoordPrecision.NONE) {
				for (PushDevice device : nearby(alert, seen, incident)) {
					this.deliveries.insertAlert(device.id(), alert.getId(), topic(), withPerson(device), now,
							now.plus(ALERT_GIVE_UP));
				}
			}
			this.alerts.markTargeted(alert.getId(), now);
		});
	}

	private List<PushDevice> nearby(Alert alert, PushAlert seen, List<Long> incident) {
		double lat = alert.getLastSeenLat().doubleValue();
		double lng = alert.getLastSeenLng().doubleValue();
		double latRange = MAX_RADIUS_KM * 1.01 / KM_PER_DEGREE;
		double lngRange = latRange / Math.cos(Math.toRadians(lat));
		return this.deliveries
			.findCandidates(alert.getLastSeenLat(), alert.getLastSeenLng(), latRange, lngRange, seen.test(),
					seen.firstSeenAt(), incident)
			.stream()
			.filter((device) -> GeoDistance.kilometers(device.regionLat().doubleValue(),
					device.regionLng().doubleValue(), lat, lng) <= device.radiusKm())
			.toList();
	}

	/** 아이폰은 처음 알림이 지워지는 것을 확인하기 전까지 실종자 정보를 보내지 않는다(research.md 4장). */
	private boolean withPerson(PushDevice device) {
		return this.properties.isAppleDetails() || !URI.create(device.endpoint()).getHost().endsWith(".push.apple.com");
	}

	private String topic() {
		byte[] value = new byte[24];
		this.random.nextBytes(value);
		return WebPushCrypto.encode(value);
	}

	private OffsetDateTime now() {
		return OffsetDateTime.now(this.clock);
	}

}
