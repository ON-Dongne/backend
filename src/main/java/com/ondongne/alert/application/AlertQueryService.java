package com.ondongne.alert.application;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.ondongne.alert.api.dto.AlertDetailResponse;
import com.ondongne.alert.api.dto.AlertSummaryResponse;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AlertVisibility;
import com.ondongne.alert.domain.CoordPrecision;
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
 * <p>해제된 경보는 어떤 조회에서도 나오지 않는다(FR-019). 003부터 시민 목록은 공개({@code PUBLIC}) 경보만, 상세·사진은 검증
 * 전({@code PENDING_REVIEW})을 뺀 경보만 준다. 다른 도메인의 시민 쪽 입구는 {@link #isJoinable(long)}과
 * {@link #isCitizenVisible(long)}으로 판정한다(003 contracts/alerts-delta.md 3절).
 */
@Service
@Transactional(readOnly = true)
public class AlertQueryService {

	private static final Map<String, MediaType> PHOTO_TYPES = Map.of("jpg", MediaType.IMAGE_JPEG, "png",
			MediaType.IMAGE_PNG, "webp", MediaType.parseMediaType("image/webp"));

	/** 시민 상세가 200인 visibility. {@link AlertVisibility#isCitizenVisible()}와 같다. */
	private static final EnumSet<AlertVisibility> CITIZEN_VISIBLE = EnumSet.copyOf(
			EnumSet.allOf(AlertVisibility.class).stream().filter(AlertVisibility::isCitizenVisible).toList());


	/** {@code sources}에 적는 순서. 연결된 사건의 대표는 안전Dream이다(research 3-5). */
	private static final List<AlertSource> SOURCE_ORDER = List.of(AlertSource.SAFE182, AlertSource.DISASTER_SMS,
			AlertSource.TEST);

	private final AlertRepository alertRepository;

	private final LocalPhotoStorage photoStorage;

	public AlertQueryService(AlertRepository alertRepository, LocalPhotoStorage photoStorage) {
		this.alertRepository = alertRepository;
		this.photoStorage = photoStorage;
	}

	/**
	 * 경보가 있고 진행 중({@code ACTIVE})이면 {@code true}. 없거나 해제된 경보는 {@code false}다. 공개 여부(visibility)는 보지
	 * 않는다. 기존 수색의 위치 전송·종료, 내부 집계, 관리자 API가 쓴다(003 contracts/alerts-delta.md 3절).
	 */
	public boolean isActive(long alertId) {
		return this.alertRepository.existsByIdAndStatus(alertId, AlertStatus.ACTIVE);
	}

	/**
	 * 진행 중이고 새 수색 참여를 받는 경보({@code PUBLIC})이면 {@code true}. 002 수색 시작이 쓴다(FR-018a). 같은 사건에 진행 중
	 * 안전Dream 경보가 있으면 그 경보(대표)도 참여를 받아야 한다(FR-018, tasks T060). 대표가 해제됐거나 연결이 풀리면 자기 공개
	 * 상태만 본다. 대표가 공개여도 자기 경보가 검증 전이면 받지 않는다(FR-005a).
	 */
	public boolean isJoinable(long alertId) {
		return this.alertRepository.findById(alertId).filter(this::joinable).isPresent();
	}

	/**
	 * 진행 중이고 시민 상세가 보이는 경보({@code PUBLIC}, {@code HIDDEN_MISSING}, {@code HIDDEN_EXPIRED})이면 {@code true}.
	 * 검증 전 경보는 없는 경보와 같게 {@code false}다. 004 제보·공개 밀집도·공개 실시간이 쓴다(FR-005a).
	 */
	public boolean isCitizenVisible(long alertId) {
		return this.alertRepository.existsByIdAndStatusAndVisibilityIn(alertId, AlertStatus.ACTIVE, CITIZEN_VISIBLE);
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
	 * 관제 화면용 진행 중 경보 전부(공개 여부 상관없이)를 최근 발령순으로, 실종자와 착의까지 읽는다(003 contracts/admin-sync.md
	 * 1·2절). 관리자 API만 쓴다.
	 */
	public List<Alert> listActiveForAdmin() {
		return this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
	}

	/**
	 * 진행 중 공개 경보 목록 (FR-013, FR-014, 003 contracts/alerts-delta.md 1절).
	 *
	 * <p>같은 사건에 묶인 경보는 한 장으로 나오고 대표는 안전Dream 경보다. 사건에 진행 중 안전Dream 경보가 있으면 다른 출처 경보는
	 * 목록에서 빠지고, 카드가 보일지는 대표의 {@code visibility}를 따른다(FR-018, research 3-5). 안전Dream 경보가 해제돼 사건에
	 * 남지 않았으면 남은 경보가 자기 카드로 나온다.
	 *
	 * <p>위치가 있으면 마지막 목격 지점까지 직선거리가 {@code radiusKm} 이하인 경보만 가까운 순으로 주고, 좌표를 모르는
	 * ({@code coordPrecision = NONE}) 경보는 뺀다. 위치가 없으면 진행 중 공개 경보 전체를 최근 발령순으로 주며
	 * {@code distanceKm}는 {@code null}이다. 반경 판정과 정렬은 반올림 전 거리로 한다.
	 * @param location 시민 위치. 없으면 {@code null}
	 * @param radiusKm 1, 2, 3, 5 중 하나(컨트롤러가 검증). 위치가 없으면 쓰지 않는다
	 */
	public List<AlertSummaryResponse> listActive(Location location, int radiusKm) {
		List<Alert> active = representativesOnly(
				this.alertRepository.findActiveWithDetailsByVisibility(AlertVisibility.PUBLIC));
		if (location == null) {
			return active.stream().map((alert) -> AlertSummaryResponse.of(alert, null, sourcesOf(alert))).toList();
		}
		return active.stream()
			.filter((alert) -> alert.getCoordPrecision() != CoordPrecision.NONE)
			.map((alert) -> new Nearby(alert, distanceTo(location, alert)))
			.filter((nearby) -> nearby.kilometers() <= radiusKm)
			.sorted(Comparator.comparingDouble(Nearby::kilometers).thenComparing((nearby) -> nearby.alert().getId()))
			.map((nearby) -> AlertSummaryResponse.of(nearby.alert(), GeoDistance.roundToTenth(nearby.kilometers()),
					sourcesOf(nearby.alert())))
			.toList();
	}

	/**
	 * 시민 상세 (FR-015). 진행 중이고 검증 전이 아닌 경보만 준다({@link #isCitizenVisible(long)}과 같은 조건).
	 * @throws BusinessException 경보가 없거나 해제됐거나 검증 전이면 셋을 구별하지 않고 {@code ALERT_NOT_FOUND}(FR-019,
	 * FR-005a)
	 */
	public AlertDetailResponse getActiveDetail(long alertId) {
		return this.alertRepository.findActiveWithDetailsByIdAndVisibilityIn(alertId, CITIZEN_VISIBLE)
			.map((alert) -> AlertDetailResponse.of(alert, sourcesOf(alert), joinable(alert)))
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
	}

	/**
	 * 시민 상세가 보이는 경보의 실종자 사진. 경보가 없거나 해제됐거나 검증 전이거나 사진이 없으면 비어 있고, 넷을 구별하지
	 * 않는다(FR-019, FR-005a).
	 */
	public Optional<AlertPhoto> findActivePhoto(long alertId) {
		return this.alertRepository.findById(alertId)
			.filter(Alert::isCitizenVisible)
			.map(Alert::getMissingPerson)
			.map(MissingPerson::getPhotoPath)
			.flatMap((relative) -> this.photoStorage.find(relative)
				.flatMap((path) -> mediaTypeOf(path).map((type) -> new AlertPhoto(path, type))));
	}

	/**
	 * 진행 중 공개 경보 전부를 실종자, 착의와 함께 읽는다. 007 알림이 새로 공개된 경보를 찾고 글을 만들 때 쓴다. 보낼지는
	 * {@link #isJoinable(long)}로 한 번 더 본다(007 contracts/push-delivery.md 6장).
	 */
	public List<Alert> listPublicWithDetails() {
		return this.alertRepository.findActiveWithDetailsByVisibility(AlertVisibility.PUBLIC);
	}

	/** 해제된 경보의 해제 시각. 진행 중이거나 없는 경보면 비어 있다. */
	public Optional<OffsetDateTime> findReleasedAt(long alertId) {
		return this.alertRepository.findById(alertId)
			.filter((alert) -> alert.getStatus() == AlertStatus.RELEASED)
			.map(Alert::getReleasedAt);
	}

	/** 같은 사건에 묶인 경보 번호. 자기 번호와 해제된 경보도 넣는다. */
	public List<Long> findAlertIdsInSameIncident(long alertId) {
		return this.alertRepository.findById(alertId)
			.map(Alert::getIncidentId)
			.map((incidentId) -> this.alertRepository.findByIncidentId(incidentId)
				.stream()
				.map(Alert::getId)
				.sorted()
				.toList())
			.orElse(List.of(alertId));
	}

	/** 자기 공개 상태와, 묶여 있으면 대표(안전Dream)의 공개 상태까지 새 참여를 받는지 본다(T060). */
	private boolean joinable(Alert alert) {
		if (!alert.isJoinable()) {
			return false;
		}
		if (alert.getIncidentId() == null || alert.getSource() == AlertSource.SAFE182) {
			return true;
		}
		return this.alertRepository
			.findFirstByIncidentIdAndSourceAndStatus(alert.getIncidentId(), AlertSource.SAFE182, AlertStatus.ACTIVE)
			.map(Alert::isJoinable)
			.orElse(true);
	}

	/**
	 * 사건에 묶인 경보 중 대표(안전Dream)가 아닌 것을 뺀다. 대표가 숨김이라 목록에 없어도 다른 출처 경보로 대신 보이지 않는다.
	 */
	private List<Alert> representativesOnly(List<Alert> alerts) {
		Set<Long> incidentIds = alerts.stream()
			.filter((alert) -> alert.getIncidentId() != null && alert.getSource() != AlertSource.SAFE182)
			.map(Alert::getIncidentId)
			.collect(Collectors.toSet());
		if (incidentIds.isEmpty()) {
			return alerts;
		}
		Set<Long> represented = Set.copyOf(this.alertRepository.findIncidentIdsWithActiveSafe182(incidentIds));
		return alerts.stream()
			.filter((alert) -> alert.getIncidentId() == null || alert.getSource() == AlertSource.SAFE182
					|| !represented.contains(alert.getIncidentId()))
			.toList();
	}

	/**
	 * 경보가 묶인 사건의 출처를 대표(안전Dream) 먼저 준다. 단독 경보는 자기 출처 하나다.
	 */
	private List<AlertSource> sourcesOf(Alert alert) {
		if (alert.getIncidentId() == null) {
			return List.of(alert.getSource());
		}
		List<AlertSource> linked = this.alertRepository.findActiveSourcesByIncidentId(alert.getIncidentId());
		if (linked.isEmpty()) {
			return List.of(alert.getSource());
		}
		return linked.stream().distinct().sorted(Comparator.comparingInt(SOURCE_ORDER::indexOf)).toList();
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
