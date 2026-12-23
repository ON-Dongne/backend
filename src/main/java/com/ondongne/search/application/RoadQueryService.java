package com.ondongne.search.application;

import java.util.List;
import java.util.Optional;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.api.dto.RoadsResponse;
import com.ondongne.search.api.dto.RoadsResponse.Attribution;
import com.ondongne.search.api.dto.RoadsResponse.Piece;
import com.ondongne.search.api.dto.RoadsResponse.Status;
import com.ondongne.search.application.LastSeenReader.LastSeen;
import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.TrackEvaluator;

import org.springframework.stereotype.Service;

/**
 * 안 간 길을 그릴 주변 길을 돌려준다 (008 contracts/roads-api.md 1장). 전제 검사는 {@link DensityQueryService}와 같다.
 */
@Service
public class RoadQueryService {

	private final AlertQueryService alertQueryService;

	private final SearchDensityPurgeService purgeService;

	private final LastSeenReader lastSeenReader;

	private final RoadStore roads;

	private final double radiusM;

	public RoadQueryService(AlertQueryService alertQueryService, SearchDensityPurgeService purgeService,
			LastSeenReader lastSeenReader, RoadStore roads, RoadProperties properties) {
		this.alertQueryService = alertQueryService;
		this.purgeService = purgeService;
		this.lastSeenReader = lastSeenReader;
		this.roads = roads;
		this.radiusM = properties.getRoads().getDotRadiusM();
	}

	public RoadsResponse getRoads(long alertId) {
		if (!this.alertQueryService.isCitizenVisible(alertId)) {
			if (this.alertQueryService.isReleased(alertId)) {
				this.purgeService.purgeByAlertId(alertId);
			}
			throw new BusinessException(ErrorCode.ALERT_NOT_FOUND);
		}
		Optional<LastSeen> exact = this.lastSeenReader.find(alertId).filter(LastSeen::exact);
		if (exact.isEmpty()) {
			return response(alertId, Status.NO_EXACT_LOCATION, List.of());
		}
		LastSeen lastSeen = exact.get();
		if (!this.roads.covers(lastSeen.lat(), lastSeen.lng())) {
			return response(alertId, Status.NO_ROAD_DATA, List.of());
		}
		List<Piece> pieces = this.roads.findNear(lastSeen.lat(), lastSeen.lng(), this.radiusM)
			.stream()
			.filter((piece) -> piece.kind() != Kind.LINK && isInside(piece.middle(), lastSeen))
			.map((piece) -> new Piece(piece.id(), piece.kind().name(), toPath(piece)))
			.toList();
		return response(alertId, Status.READY, pieces);
	}

	/** {@code [위도, 경도]} 목록. */
	static List<double[]> toPath(RoadPiece piece) {
		return piece.path().stream().map((p) -> new double[] { p.lat(), p.lng() }).toList();
	}

	private boolean isInside(Point point, LastSeen center) {
		return TrackEvaluator.haversineMeters(point.lat(), point.lng(), center.lat(), center.lng()) <= this.radiusM;
	}

	private RoadsResponse response(long alertId, Status status, List<Piece> pieces) {
		return new RoadsResponse(alertId, status, this.roads.version().orElse(null), pieces,
				Attribution.OPEN_STREET_MAP);
	}

}
