package com.ondongne.search.application;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.api.dto.DensityResponse;
import com.ondongne.search.api.dto.DensityResponse.CellItem;
import com.ondongne.search.api.dto.DensityResponse.Line;
import com.ondongne.search.api.dto.DensityResponse.Roads;
import com.ondongne.search.application.LastSeenReader.LastSeen;
import com.ondongne.search.domain.DensityCell;
import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.infra.DensityCellRepository;
import com.ondongne.search.infra.DensityCellRepository.CellSnapshot;
import com.ondongne.search.infra.RoadFootprintVisitRepository;
import com.ondongne.search.infra.RoadFootprintVisitRepository.ParticipantCounts;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 발길 밀집도 조회 서비스 (F16, 헌법 II, 헌법 V, 008 contracts/roads-api.md 2장).
 * 대표 좌표 반경으로 자르지 않고 유효 집계 셀 전체를 비식별 형태로 돌려준다.
 */
@Service
public class DensityQueryService {

	private final AlertQueryService alertQueryService;

	private final DensityCellRepository cellRepository;

	private final RoadFootprintVisitRepository roadVisitRepository;

	private final RoadStore roads;

	private final LastSeenReader lastSeenReader;

	private final SearchDensityPurgeService purgeService;

	private final Clock clock;

	public DensityQueryService(AlertQueryService alertQueryService, DensityCellRepository cellRepository,
			RoadFootprintVisitRepository roadVisitRepository, RoadStore roads, LastSeenReader lastSeenReader,
			SearchDensityPurgeService purgeService, Clock clock) {
		this.alertQueryService = alertQueryService;
		this.cellRepository = cellRepository;
		this.roadVisitRepository = roadVisitRepository;
		this.roads = roads;
		this.lastSeenReader = lastSeenReader;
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

	/** 시민에게 보이는 진행 중 경보 가운데 공개된 발길이 있는 것의 번호. */
	public List<Long> findAlertIdsWithFootprints() {
		return this.cellRepository.findAlertIds().stream().filter(this.alertQueryService::isCitizenVisible).toList();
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
		List<Point> places = cells.stream().map((cell) -> centerOf(cell.cellHash())).toList();
		String version = this.roads.version().orElse(null);
		Roads roadsItem = null;
		if (version != null && canDrawRoads(alertId, places)) {
			ParticipantCounts counts = this.roadVisitRepository.countParticipants(alertId, version);
			roadsItem = toRoads(version, counts, places);
			if (counts.updatedAt() != null && (maxUpdatedAt == null || counts.updatedAt().isAfter(maxUpdatedAt))) {
				maxUpdatedAt = counts.updatedAt();
			}
		}
		OffsetDateTime updatedAt = (maxUpdatedAt != null) ? maxUpdatedAt : nowKst();
		return new DensityResponse(alertId, updatedAt, cells, roadsItem);
	}

	/** 정확한 목격 지점이 있으면 그 자리, 없으면 발길이 있는 자리 가운데 하나라도 길 자료가 있어야 한다. */
	private boolean canDrawRoads(long alertId, List<Point> places) {
		Optional<LastSeen> exact = this.lastSeenReader.find(alertId).filter(LastSeen::exact);
		if (exact.isPresent()) {
			return this.roads.covers(exact.get().lat(), exact.get().lng());
		}
		return places.isEmpty() || places.stream().anyMatch((place) -> this.roads.covers(place.lat(), place.lng()));
	}

	private Roads toRoads(String version, ParticipantCounts counts, List<Point> places) {
		// 칠해진 조각은 모두 공개된 네모 칸 옆에 있다
		Map<String, RoadPiece> pieces = this.roads.findByIds(counts.roads().keySet(), places);
		List<Line> lines = new ArrayList<>(counts.roads().size());
		counts.roads().forEach((id, count) -> {
			RoadPiece piece = pieces.get(id);
			if (piece != null) {
				lines.add(new Line(id, count, DensityCell.levelFor(count), RoadQueryService.toPath(piece)));
			}
		});
		List<CellItem> offRoadCells = counts.cells()
			.entrySet()
			.stream()
			.map((cell) -> new CellItem(cell.getKey(), cell.getValue(), DensityCell.levelFor(cell.getValue())))
			.toList();
		return new Roads(version, lines, offRoadCells);
	}

	private static Point centerOf(String cellHash) {
		Geohash.Bounds bounds = Geohash.decodeBounds(cellHash);
		return new Point(bounds.centerLat(), bounds.centerLng());
	}

	private OffsetDateTime nowKst() {
		return OffsetDateTime.now(this.clock)
			.atZoneSameInstant(TimeConfig.KST)
			.toOffsetDateTime()
			.truncatedTo(ChronoUnit.MICROS);
	}

}
