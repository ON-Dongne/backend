package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.api.dto.DensityResponse;
import com.ondongne.search.api.dto.DensityResponse.CellItem;
import com.ondongne.search.infra.DensityCellRepository;
import com.ondongne.search.infra.DensityCellRepository.CellSnapshot;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 발길 밀집도 조회 서비스 (F16, 헌법 II, 헌법 V).
 * 대표 좌표 반경으로 자르지 않고 유효 집계 셀 전체를 비식별 형태로 돌려준다.
 */
@Service
public class DensityQueryService {

	private final AlertQueryService alertQueryService;

	private final DensityCellRepository cellRepository;

	private final SearchDensityPurgeService purgeService;

	private final Clock clock;

	public DensityQueryService(AlertQueryService alertQueryService, DensityCellRepository cellRepository,
			SearchDensityPurgeService purgeService, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.cellRepository = cellRepository;
		this.purgeService = purgeService;
		this.clock = clock;
	}

	public DensityResponse getDensity(long alertId) {
		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			if (this.alertQueryService.isReleased(alertId)) {
				this.purgeService.purgeByAlertId(alertId);
			}
			throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
		}
		return loadSnapshot(alertId);
	}

	@Transactional(readOnly = true)
	public DensityResponse loadSnapshot(long alertId) {
		List<CellSnapshot> snapshots = this.cellRepository.findAllByAlertId(alertId);
		List<CellItem> cells = new ArrayList<>(snapshots.size());
		OffsetDateTime maxUpdatedAt = null;
		for (CellSnapshot snapshot : snapshots) {
			cells.add(new CellItem(snapshot.cellHash(), snapshot.participantCount(), snapshot.level()));
			if (maxUpdatedAt == null || snapshot.updatedAt().isAfter(maxUpdatedAt)) {
				maxUpdatedAt = snapshot.updatedAt();
			}
		}
		OffsetDateTime updatedAt = (maxUpdatedAt != null) ? maxUpdatedAt : nowKst();
		return new DensityResponse(alertId, updatedAt, cells);
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

}
