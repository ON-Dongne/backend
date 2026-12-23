package com.ondongne.realtime.infra;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import com.ondongne.search.api.dto.DensityResponse;
import com.ondongne.search.application.DensityQueryService;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 기본 {@link AlertRealtimePublisher} 구현체.
 * 활성 트랜잭션이 있으면 {@code afterCommit} 시점에 발행하고, 같은 트랜잭션 내 중복 밀집도 발행은 1회로 병합한다.
 */
@Component
public class DefaultAlertRealtimePublisher implements AlertRealtimePublisher {

	private static final Object DENSITY_SYNC_KEY = new Object();

	private final AlertQueryService alertQueryService;

	private final DensityQueryService densityQueryService;

	private final WebSocketSessionRegistry sessionRegistry;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	public DefaultAlertRealtimePublisher(AlertQueryService alertQueryService, DensityQueryService densityQueryService,
			WebSocketSessionRegistry sessionRegistry, JsonMapper jsonMapper, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.densityQueryService = densityQueryService;
		this.sessionRegistry = sessionRegistry;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	@Override
	public void publishDensityUpdated(long alertId) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()
				|| !TransactionSynchronizationManager.isSynchronizationActive()) {
			sendDensityUpdated(alertId);
			return;
		}
		@SuppressWarnings("unchecked")
		Set<Long> scheduled = (Set<Long>) TransactionSynchronizationManager.getResource(DENSITY_SYNC_KEY);
		if (scheduled == null) {
			scheduled = new HashSet<>();
			TransactionSynchronizationManager.bindResource(DENSITY_SYNC_KEY, scheduled);
			Set<Long> alertIds = scheduled;
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					for (Long id : alertIds) {
						sendDensityUpdated(id);
					}
				}

				@Override
				public void afterCompletion(int status) {
					TransactionSynchronizationManager.unbindResourceIfPossible(DENSITY_SYNC_KEY);
				}
			});
		}
		scheduled.add(alertId);
	}

	@Override
	public void publishReportUpdated(long alertId, long reportId, String action, String status, long unhandledReports) {
		OffsetDateTime now = nowKst();
		runAfterCommit(() -> {
			Map<String, Object> payload = new HashMap<>();
			payload.put("type", "REPORT_UPDATED");
			payload.put("alertId", alertId);
			payload.put("reportId", reportId);
			payload.put("action", action);
			payload.put("status", status);
			payload.put("unhandledReports", unhandledReports);
			payload.put("updatedAt", now);
			this.sessionRegistry.broadcastToAdmins(this.jsonMapper.writeValueAsString(payload));
		});
	}

	@Override
	public void publishKpiUpdated(Long alertId, long activeSearchers, long unhandledReports) {
		OffsetDateTime now = nowKst();
		runAfterCommit(() -> {
			Map<String, Object> payload = new HashMap<>();
			payload.put("type", "KPI_UPDATED");
			payload.put("alertId", alertId);
			payload.put("activeSearchers", activeSearchers);
			payload.put("unhandledReports", unhandledReports);
			payload.put("updatedAt", now);
			this.sessionRegistry.broadcastToAdmins(this.jsonMapper.writeValueAsString(payload));
		});
	}

	@Override
	public void publishAlertReleased(long alertId, OffsetDateTime releasedAt) {
		OffsetDateTime timestamp = (releasedAt != null) ? TimeConfig.toKst(releasedAt) : nowKst();
		runAfterCommit(() -> {
			Map<String, Object> payload = Map.of("type", "ALERT_RELEASED", "alertId", alertId, "releasedAt",
					timestamp);
			String json = this.jsonMapper.writeValueAsString(payload);
			this.sessionRegistry.broadcastToAlertAndClose(alertId, json);
			this.sessionRegistry.broadcastToAdmins(json);
		});
	}

	private void sendDensityUpdated(long alertId) {
		if (!this.alertQueryService.isActive(alertId)) {
			return;
		}
		DensityResponse snapshot = this.densityQueryService.loadSnapshot(alertId);
		Map<String, Object> payload = new HashMap<>();
		payload.put("type", "DENSITY_UPDATED");
		payload.put("alertId", snapshot.alertId());
		payload.put("updatedAt", snapshot.updatedAt());
		payload.put("cells", snapshot.cells());
		payload.put("roads", snapshot.roads());
		String json = this.jsonMapper.writeValueAsString(payload);
		if (this.alertQueryService.isCitizenVisible(alertId)) {
			this.sessionRegistry.broadcastToAlert(alertId, json);
		}
		this.sessionRegistry.broadcastToAdmins(json);
	}

	private static void runAfterCommit(Runnable action) {
		if (TransactionSynchronizationManager.isActualTransactionActive()
				&& TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					action.run();
				}
			});
		}
		else {
			action.run();
		}
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

}
