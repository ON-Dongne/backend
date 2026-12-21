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
import com.ondongne.common.error.ErrorResponse;
import com.ondongne.common.error.ErrorResponse.FieldError;
import com.ondongne.common.error.ErrorResponse.Reason;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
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
@Tag(name = "경보 조회", description = "로그인 없이 부르는 공개 API. 해제된 경보는 어떤 응답에도 나오지 않는다")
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
	@Operation(summary = "진행 중 경보 목록",
			description = "위치가 있으면 반경 안의 경보를 가까운 순으로, 없으면 전체를 최근 발령순으로 준다. "
					+ "위치가 없으면 `distanceKm`는 `null`이고, 해당하는 경보가 없으면 빈 배열이다.")
	@ApiResponse(responseCode = "200", description = "진행 중 경보 목록")
	@ApiResponse(responseCode = "400",
			description = "`INVALID_INPUT`. `lat`·`lng` 중 하나만 보냈거나 값이 범위를 벗어났다. `fieldErrors`에 항목과 이유가 있다",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping
	public ResponseEntity<List<AlertSummaryResponse>> list(
			@Parameter(description = "시민 위치의 위도. `lng`와 함께 보낸다") @RequestParam(required = false) Double lat,
			@Parameter(description = "시민 위치의 경도. `lat`과 함께 보낸다") @RequestParam(required = false) Double lng,
			@Parameter(description = "반경(km). 1, 2, 3, 5 중 하나이고 없으면 2다. 위치가 없으면 결과에 영향이 없다") @Schema(
					allowableValues = { "1", "2", "3", "5" },
					defaultValue = "2") @RequestParam(required = false) Integer radiusKm) {
		Location location = validatedLocation(lat, lng, radiusKm);
		int radius = (radiusKm != null) ? radiusKm : DEFAULT_RADIUS_KM;
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.alertQueryService.listActive(location, radius));
	}

	/**
	 * 경보 상세 (S-02). 없거나 해제된 경보는 같은 {@code 404 ALERT_NOT_FOUND}다.
	 */
	@Operation(summary = "경보 상세",
			description = "진행 중 경보의 원문, 실종자 정보, 착의를 준다. `null`은 미상이다. "
					+ "`appearance.extractStatus`가 `PENDING`이나 `FAILED`면 착의의 나머지 항목은 모두 `null`이다.")
	@ApiResponse(responseCode = "200", description = "진행 중 경보")
	@ApiResponse(responseCode = "400", description = "`INVALID_INPUT`. `alertId`가 숫자가 아니다",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "`ALERT_NOT_FOUND`. 없는 경보와 해제된 경보를 구별하지 않고 같은 본문을 준다",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/{alertId}")
	public ResponseEntity<AlertDetailResponse> detail(
			@Parameter(description = "경보 번호") @PathVariable long alertId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.alertQueryService.getActiveDetail(alertId));
	}

	/**
	 * 실종자 사진. 진행 중 경보에 사진이 있을 때만 원본 형식으로 주고, 없거나 해제·부재면 {@code 404 ALERT_NOT_FOUND}다.
	 */
	@Operation(summary = "실종자 사진", description = "진행 중 경보의 사진을 원본 형식 그대로 준다.")
	@ApiResponse(responseCode = "200", description = "사진 본문. `Content-Type`은 원본 형식이다",
			content = @Content(mediaType = MediaType.ALL_VALUE, schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "400", description = "`INVALID_INPUT`. `alertId`가 숫자가 아니다",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "`ALERT_NOT_FOUND`. 사진이 없거나, 경보가 없거나 해제됐다",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/{alertId}/photo")
	public ResponseEntity<Resource> photo(@Parameter(description = "경보 번호") @PathVariable long alertId) {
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
