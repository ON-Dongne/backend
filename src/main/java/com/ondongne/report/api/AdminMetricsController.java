package com.ondongne.report.api;

import com.ondongne.report.application.AdminMetricsQueryService;
import com.ondongne.report.application.AdminMetricsQueryService.AdminMetrics;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 관제 상단 지표 컨트롤러 (003 연동, T-5).
 */
@RestController
@RequestMapping("/api/admin")
public class AdminMetricsController {

	private final AdminMetricsQueryService metricsQueryService;

	public AdminMetricsController(AdminMetricsQueryService metricsQueryService) {
		this.metricsQueryService = metricsQueryService;
	}

	@GetMapping("/metrics")
	public ResponseEntity<AdminMetrics> getMetrics(@RequestParam(value = "alertId", required = false) Long alertId) {
		AdminMetrics body = this.metricsQueryService.getMetrics(alertId);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
