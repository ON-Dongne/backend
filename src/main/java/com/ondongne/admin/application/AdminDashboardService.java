package com.ondongne.admin.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.admin.api.dto.AdminAlertResponse;
import com.ondongne.admin.api.dto.AdminDashboardResponse;
import com.ondongne.admin.api.dto.AdminDashboardResponse.ActiveAlerts;
import com.ondongne.admin.api.dto.SourceStateResponse;
import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertVisibility;
import com.ondongne.alert.sync.SourceStateService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * S-08 관제 화면의 KPI·동기화 상태·경보 목록 (tasks T041, contracts/admin-sync.md 1·2절, FR-021·022). 경보와 출처 상태는 alert
 * 도메인 서비스로 읽고 테이블을 직접 읽지 않는다.
 */
@Service
@Transactional(readOnly = true)
public class AdminDashboardService {

	private final AlertQueryService alertQueryService;

	private final SourceStateService sourceStateService;

	private final Clock clock;

	public AdminDashboardService(AlertQueryService alertQueryService, SourceStateService sourceStateService,
			Clock clock) {
		this.alertQueryService = alertQueryService;
		this.sourceStateService = sourceStateService;
		this.clock = clock;
	}

	public AdminDashboardResponse dashboard() {
		List<Alert> active = this.alertQueryService.listActiveForAdmin();
		int test = 0;
		int published = 0;
		int pending = 0;
		int hidden = 0;
		for (Alert alert : active) {
			if (alert.getSource() == AlertSource.TEST) {
				test++;
				continue;
			}
			switch (alert.getVisibility()) {
				case PUBLIC -> published++;
				case PENDING_REVIEW -> pending++;
				case HIDDEN_MISSING, HIDDEN_EXPIRED -> hidden++;
			}
		}
		List<SourceStateResponse> sources = this.sourceStateService.list()
			.stream()
			.map(SourceStateResponse::of)
			.toList();
		return new AdminDashboardResponse(new ActiveAlerts(published, pending, hidden, test), sources,
				OffsetDateTime.now(this.clock));
	}

	/**
	 * @param visibility 거를 공개 상태. {@code null}이면 진행 중 경보 전부
	 */
	public List<AdminAlertResponse> alerts(AlertVisibility visibility) {
		return this.alertQueryService.listActiveForAdmin()
			.stream()
			.filter((alert) -> visibility == null || alert.getVisibility() == visibility)
			.map(AdminAlertResponse::of)
			.toList();
	}

}
