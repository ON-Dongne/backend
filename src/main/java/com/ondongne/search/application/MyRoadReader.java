package com.ondongne.search.application;

import java.util.Comparator;
import java.util.List;

import com.ondongne.search.api.dto.MyRoadResponse;
import com.ondongne.search.api.dto.MyRoadResponse.Line;
import com.ondongne.search.domain.RoadMatcher;
import com.ondongne.search.domain.RoadMatcher.MatchPoint;
import com.ondongne.search.domain.RoadMatcher.MatchResult;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 본인 화면에 그릴 길 (008 contracts/roads-api.md 3장). 저장하지 않고 물을 때마다 전체 기록으로 맞춘다.
 */
@Component
public class MyRoadReader {

	private static final Logger log = LoggerFactory.getLogger(MyRoadReader.class);

	private final RoadMatcher matcher;

	private final RoadStore roads;

	public MyRoadReader(RoadMatcher matcher, RoadStore roads) {
		this.matcher = matcher;
		this.roads = roads;
	}

	/** 길 자료가 없거나 맞추다 실패하면 {@code null}. 화면은 002의 구간을 그린다. */
	public MyRoadResponse read(long sessionId, List<List<AcceptedSegmentPoint>> segments) {
		String version = this.roads.version().orElse(null);
		if (version == null) {
			return null;
		}
		try {
			List<List<MatchPoint>> points = RoadFootprintCalculator.toMatchPoints(segments);
			MatchResult result = this.matcher.match(points, this.roads);
			List<Point> places = points.stream().flatMap(List::stream).map((p) -> new Point(p.lat(), p.lng())).toList();
			List<Line> lines = this.roads.findByIds(result.pieceIds(), places)
				.values()
				.stream()
				.sorted(Comparator.comparing(RoadPiece::id))
				.map((piece) -> new Line(piece.id(), RoadQueryService.toPath(piece)))
				.toList();
			List<List<double[]>> loose = result.loose()
				.stream()
				.map((run) -> run.stream().map((p) -> new double[] { p.lat(), p.lng() }).toList())
				.toList();
			return new MyRoadResponse(version, lines, loose);
		}
		catch (RuntimeException ex) {
			log.warn("본인 길을 맞추지 못해 이동 구간만 보낸다: session=S:{}, error={}", sessionId, ex.getClass().getSimpleName());
			return null;
		}
	}

}
