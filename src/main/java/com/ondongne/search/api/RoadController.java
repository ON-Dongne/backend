package com.ondongne.search.api;

import com.ondongne.search.api.dto.RoadsResponse;
import com.ondongne.search.application.RoadQueryService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 주변 길 조회 컨트롤러 (008, 비로그인 허용). 목격 지점 둘레의 길이 기기에 남지 않게 저장하지 못하게 한다.
 */
@RestController
@RequestMapping("/api/alerts")
public class RoadController {

	private final RoadQueryService roadQueryService;

	public RoadController(RoadQueryService roadQueryService) {
		this.roadQueryService = roadQueryService;
	}

	@GetMapping("/{alertId}/roads")
	public ResponseEntity<RoadsResponse> getRoads(@PathVariable long alertId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.roadQueryService.getRoads(alertId));
	}

}
