package com.ondongne.admin.api;

import java.util.List;
import java.util.Locale;

import com.ondongne.admin.api.dto.AdminAlertResponse;
import com.ondongne.admin.api.dto.AdminDashboardResponse;
import com.ondongne.admin.application.AdminDashboardService;
import com.ondongne.alert.domain.AlertVisibility;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관제 KPI·동기화 상태와 관제용 경보 목록 (contracts/admin-sync.md 1·2절). 권한은 보안 설정이 관리자만 허용한다(FR-026).
 */
@RestController
@RequestMapping("/api/admin")
public class AdminDashboardController {

	private final AdminDashboardService dashboardService;

	public AdminDashboardController(AdminDashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@GetMapping("/dashboard")
	public ResponseEntity<AdminDashboardResponse> dashboard() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.dashboardService.dashboard());
	}

	/** {@code visibility}로 거를 수 있다. 모르는 값은 {@code 400 INVALID_INPUT}. */
	@GetMapping("/alerts")
	public ResponseEntity<List<AdminAlertResponse>> alerts(
			@RequestParam(name = "visibility", required = false) String visibility) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(this.dashboardService.alerts(parseVisibility(visibility)));
	}

	private static AlertVisibility parseVisibility(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return AlertVisibility.valueOf(raw.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw BusinessException.invalidField("visibility", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

}
