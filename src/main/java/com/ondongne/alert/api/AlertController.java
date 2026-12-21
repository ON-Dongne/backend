package com.ondongne.alert.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.ondongne.alert.api.dto.AlertDetailResponse;
import com.ondongne.alert.api.dto.AlertSummaryResponse;
import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.application.AlertQueryService.AlertPhoto;
import com.ondongne.alert.application.AlertQueryService.Location;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.common.error.ErrorResponse.FieldError;
import com.ondongne.common.error.ErrorResponse.Reason;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 경보 조회 API (contracts/alerts.md). 로그인 없이 부른다(헌법 I, FR-012). 조회 응답에는 모두
 * {@code Cache-Control: no-store}를 붙여 해제된 경보가 캐시로 되살아나지 않게 한다(contracts/common.md).
 */
@RestController
@RequestMapping("/api/alerts")
public class AlertController {

	/** 반경 선택지 (FR-014). */
	static final Set<Integer> RADIUS_OPTIONS = Set.of(1, 2, 3, 5);

	static final int DEFAULT_RADIUS_KM = 2;

	private final AlertQueryService alertQueryService;

	public AlertController(AlertQueryService alertQueryService) {
		this.alertQueryService = alertQueryService;
	}

	/**
	 * 진행 중 경보 목록 (S-01). {@code lat}·{@code lng}는 함께 보내거나 함께 빼야 한다.
	 */
	@GetMapping
	public ResponseEntity<List<AlertSummaryResponse>> list(@RequestParam(required = false) Double lat,
			@RequestParam(required = false) Double lng, @RequestParam(required = false) Integer radiusKm) {
		Location location = validatedLocation(lat, lng, radiusKm);
		int radius = (radiusKm != null) ? radiusKm : DEFAULT_RADIUS_KM;
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.alertQueryService.listActive(location, radius));
	}

	/**
	 * 경보 상세 (S-02). 없거나 해제된 경보는 같은 {@code 404 ALERT_NOT_FOUND}다.
	 */
	@GetMapping("/{alertId}")
	public ResponseEntity<AlertDetailResponse> detail(@PathVariable long alertId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.alertQueryService.getActiveDetail(alertId));
	}

	/**
	 * 실종자 사진. 진행 중 경보에 사진이 있을 때만 원본 형식으로 주고, 없거나 해제·부재면 {@code 404 ALERT_NOT_FOUND}다.
	 */
	@GetMapping("/{alertId}/photo")
	public ResponseEntity<Resource> photo(@PathVariable long alertId) {
		AlertPhoto photo = this.alertQueryService.findActivePhoto(alertId)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.contentType(photo.mediaType())
			.body(new FileSystemResource(photo.path()));
	}

	/**
	 * 쿼리를 검증한다(data-model.md 검증 규칙 요약). 오류는 한 번에 모아 {@code 400 INVALID_INPUT}으로 돌려준다.
	 * 응답에는 항목 이름과 이유만 넣고 값은 넣지 않는다.
	 * @return 위치가 없으면 {@code null}
	 */
	static Location validatedLocation(Double lat, Double lng, Integer radiusKm) {
		List<FieldError> errors = new ArrayList<>();
		if (lat != null && lng == null) {
			errors.add(new FieldError("lng", Reason.REQUIRED));
		}
		if (lng != null && lat == null) {
			errors.add(new FieldError("lat", Reason.REQUIRED));
		}
		checkCoordinate(errors, "lat", lat, 90);
		checkCoordinate(errors, "lng", lng, 180);
		if (radiusKm != null && !RADIUS_OPTIONS.contains(radiusKm)) {
			errors.add(new FieldError("radiusKm", Reason.OUT_OF_RANGE));
		}
		if (!errors.isEmpty()) {
			throw new BusinessException(ErrorCode.INVALID_INPUT, errors);
		}
		return (lat != null) ? new Location(lat, lng) : null;
	}

	private static void checkCoordinate(List<FieldError> errors, String field, Double value, double limit) {
		if (value == null) {
			return;
		}
		if (!Double.isFinite(value)) {
			errors.add(new FieldError(field, Reason.INVALID_FORMAT));
		}
		else if (value < -limit || value > limit) {
			errors.add(new FieldError(field, Reason.OUT_OF_RANGE));
		}
	}

}
