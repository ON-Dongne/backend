package com.ondongne.search.api;

import com.ondongne.search.api.dto.DensityResponse;
import com.ondongne.search.api.dto.FootprintAlertsResponse;
import com.ondongne.search.application.DensityQueryService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공개 발길 밀집도 조회 컨트롤러 (F16, 비로그인 허용).
 */
@RestController
@RequestMapping("/api/alerts")
public class DensityController {

	private final DensityQueryService densityQueryService;

	public DensityController(DensityQueryService densityQueryService) {
		this.densityQueryService = densityQueryService;
	}

	/** 경보 바꾸기 목록에서 발길이 있는 경보를 표시할 때 쓴다. */
	@GetMapping("/footprints")
	public ResponseEntity<FootprintAlertsResponse> getAlertsWithFootprints() {
		FootprintAlertsResponse body = new FootprintAlertsResponse(this.densityQueryService.findAlertIdsWithFootprints());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	@GetMapping("/{alertId}/density")
	public ResponseEntity<DensityResponse> getDensity(@PathVariable long alertId) {
		DensityResponse body = this.densityQueryService.getDensity(alertId);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
