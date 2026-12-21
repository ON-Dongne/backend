package com.ondongne.alert.application;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.ondongne.alert.api.dto.AlertDetailResponse;
import com.ondongne.alert.api.dto.AlertSummaryResponse;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.GeoDistance;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 경보 조회. 홈 목록과 상세, 사진을 내주고, 다른 도메인(002 수색, 004 제보·관제)이 경보 상태를 확인하는 유일한 입구다
 * (contracts/alerts.md "B가 쓰는 방법"). 다른 도메인은 {@code alerts} 테이블을 직접 읽지 말고 이 서비스를 부른다.
 *
 * <p>해제된 경보는 어떤 조회에서도 나오지 않는다(FR-019).
 */
@Service
@Transactional(readOnly = true)
public class AlertQueryService {

	private static final Map<String, MediaType> PHOTO_TYPES = Map.of("jpg", MediaType.IMAGE_JPEG, "png",
			MediaType.IMAGE_PNG, "webp", MediaType.parseMediaType("image/webp"));

	private final AlertRepository alertRepository;

	private final LocalPhotoStorage photoStorage;

	public AlertQueryService(AlertRepository alertRepository, LocalPhotoStorage photoStorage) {
		this.alertRepository = alertRepository;
		this.photoStorage = photoStorage;
	}

	/**
	 * 경보가 있고 진행 중이면 {@code true}. 없거나 해제, 미검출, 만료된 경보는 {@code false}다.
	 */
	public boolean isActive(long alertId) {
		return this.alertRepository.existsByIdAndStatus(alertId, AlertStatus.ACTIVE);
	}

	/**
	 * 경보가 공식 해제({@code RELEASED}) 상태이면 {@code true}. 단순 비활성이나 조회 실패, 미존재는 {@code false}다 (헌법 V).
	 */
	public boolean isReleased(long alertId) {
		return this.alertRepository.existsByIdAndStatus(alertId, AlertStatus.RELEASED);
	}

	/**
	 * 진행 중 경보의 출처를 반환한다. 다른 도메인이 {@code alerts} 테이블을 직접 읽지 않고 TEST와 공공 경보를 구분할 때 쓴다.
	 */
	public Optional<AlertSource> findActiveSource(long alertId) {
		return this.alertRepository.findById(alertId).filter(Alert::isActive).map(Alert::getSource);
	}

	/**
	 * 진행 중 경보 목록 (FR-013, FR-014).
	 *
	 * <p>위치가 있으면 마지막 목격 지점까지 직선거리가 {@code radiusKm} 이하인 경보만 가까운 순으로 주고, 위치가 없으면
	 * 진행 중 경보 전체를 최근 발령순으로 주며 {@code distanceKm}는 {@code null}이다. 반경 판정과 정렬은 반올림 전
	 * 거리로 한다.
	 * @param location 시민 위치. 없으면 {@code null}
	 * @param radiusKm 1, 2, 3, 5 중 하나(컨트롤러가 검증). 위치가 없으면 쓰지 않는다
	 */
	public List<AlertSummaryResponse> listActive(Location location, int radiusKm) {
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		if (location == null) {
			return active.stream().map((alert) -> AlertSummaryResponse.of(alert, null)).toList();
		}
		return active.stream()
			.map((alert) -> new Nearby(alert, distanceTo(location, alert)))
			.filter((nearby) -> nearby.kilometers() <= radiusKm)
			.sorted(Comparator.comparingDouble(Nearby::kilometers).thenComparing((nearby) -> nearby.alert().getId()))
			.map((nearby) -> AlertSummaryResponse.of(nearby.alert(), GeoDistance.roundToTenth(nearby.kilometers())))
			.toList();
	}

	/**
	 * 진행 중 경보의 상세 (FR-015).
	 * @throws BusinessException 경보가 없거나 해제됐으면 둘을 구별하지 않고 {@code ALERT_NOT_FOUND}(FR-019, research 2-2)
	 */
	public AlertDetailResponse getActiveDetail(long alertId) {
		return this.alertRepository.findWithDetailsByIdAndStatus(alertId, AlertStatus.ACTIVE)
			.map(AlertDetailResponse::of)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
	}

	/**
	 * 진행 중 경보의 실종자 사진. 경보가 없거나 해제됐거나 사진이 없으면 비어 있고, 셋을 구별하지 않는다(FR-019).
	 */
	public Optional<AlertPhoto> findActivePhoto(long alertId) {
		return this.alertRepository.findById(alertId)
			.filter(Alert::isActive)
			.map(Alert::getMissingPerson)
			.map(MissingPerson::getPhotoPath)
			.flatMap((relative) -> this.photoStorage.find(relative)
				.flatMap((path) -> mediaTypeOf(path).map((type) -> new AlertPhoto(path, type))));
	}

	private static double distanceTo(Location location, Alert alert) {
		return GeoDistance.kilometers(location.lat(), location.lng(), alert.getLastSeenLat().doubleValue(),
				alert.getLastSeenLng().doubleValue());
	}

	private static Optional<MediaType> mediaTypeOf(Path path) {
		String name = path.getFileName().toString();
		int dot = name.lastIndexOf('.');
		String ext = (dot < 0) ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
		return Optional.ofNullable(PHOTO_TYPES.get(ext));
	}

	/**
	 * 시민 위치. 로그와 응답에 남기지 않는다(FR-025).
	 */
	public record Location(double lat, double lng) {
	}

	/**
	 * 사진 파일과 원본 형식.
	 */
	public record AlertPhoto(Path path, MediaType mediaType) {
	}

	private record Nearby(Alert alert, double kilometers) {
	}

}
