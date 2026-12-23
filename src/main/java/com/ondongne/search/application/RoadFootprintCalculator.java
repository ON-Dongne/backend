package com.ondongne.search.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.PublicTrackFilter.PublicTrack;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 공개해도 되는 위치로 수색 하나가 지나간 길 조각과 길 밖 칸을 고른다 (008 contracts/road-matching.md 2장, 3장).
 */
@Component
public class RoadFootprintCalculator {

	private static final Logger log = LoggerFactory.getLogger(RoadFootprintCalculator.class);

	private static final int MAX_REMEMBERED = 5_000;

	private final RoadMatcher matcher;

	private final RoadStore roads;

	/** 수색마다 마지막으로 저장한 입력의 해시. 좌표는 두지 않는다. */
	private final Map<String, ByteBuffer> remembered = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, ByteBuffer> eldest) {
			return size() > MAX_REMEMBERED;
		}
	};

	public RoadFootprintCalculator(RoadMatcher matcher, RoadStore roads) {
		this.matcher = matcher;
		this.roads = roads;
	}

	/**
	 * 저장된 길 결과를 그대로 둘 때는 비어 있다. 서버에 길 자료가 없거나, 입력이 지난번과 같거나, 맞추다 실패한 때다.
	 *
	 * @param recorded 002 판정을 통과한 전체 기록
	 * @param open 그 가운데 공개해도 되는 부분
	 */
	public Optional<Footprint> calculate(long alertId, String sessionKey, List<List<AcceptedSegmentPoint>> recorded,
			PublicTrack open) {
		String version = this.roads.version().orElse(null);
		if (version == null) {
			return Optional.empty();
		}
		Set<String> hiddenCells = new TreeSet<>(Geohash.collectVisitedCells(recorded));
		hiddenCells.removeAll(open.publicCells());

		ByteBuffer hash = hash(version, open, hiddenCells);
		if (hash.equals(recall(sessionKey))) {
			return Optional.empty();
		}
		try {
			Footprint footprint = match(version, open, hiddenCells);
			rememberAfterCommit(sessionKey, hash);
			return Optional.of(footprint);
		}
		catch (RuntimeException ex) {
			log.warn("길 맞추기에 실패해 이전 길 결과를 둔다: alertId={}, session={}, error={}", alertId, sessionKey,
					ex.getClass().getSimpleName());
			return Optional.empty();
		}
	}

	/** 다음에는 입력이 같아도 모두 다시 계산한다. */
	public void forgetAll() {
		synchronized (this.remembered) {
			this.remembered.clear();
		}
	}

	static List<List<MatchPoint>> toMatchPoints(List<List<AcceptedSegmentPoint>> segments) {
		return segments.stream().map((segment) -> segment.stream().map(RoadFootprintCalculator::toMatchPoint).toList())
			.toList();
	}

	private static MatchPoint toMatchPoint(AcceptedSegmentPoint point) {
		return new MatchPoint(point.lat(), point.lng(), point.accuracyM(), point.recordedAt());
	}

	private Footprint match(String version, PublicTrack open, Set<String> hiddenCells) {
		if (open.segments().isEmpty()) {
			return new Footprint(version, Set.of(), Set.of());
		}
		MatchResult result = this.matcher.match(toMatchPoints(open.segments()), this.roads);

		List<Point> places = open.segments()
			.stream()
			.flatMap(List::stream)
			.map((point) -> new Point(point.lat(), point.lng()))
			.toList();
		Set<String> pieceIds = new HashSet<>();
		for (RoadPiece piece : this.roads.findByIds(result.pieceIds(), places).values()) {
			// 갈림길까지 이어 칠한 조각이 아직 가려 둔 칸으로 넘어가면 어디로 갔는지 드러난다
			if (cellsAlong(piece).stream().noneMatch(hiddenCells::contains)) {
				pieceIds.add(piece.id());
			}
		}
		return new Footprint(version, pieceIds, offRoadCells(open.segments(), Set.copyOf(result.offRoad())));
	}

	private static Set<String> cellsAlong(RoadPiece piece) {
		return Geohash.collectVisitedCells(List
			.of(piece.path().stream().map((p) -> new AcceptedSegmentPoint(p.lat(), p.lng(), 0, null)).toList()));
	}

	/** 잇따라 길 밖인 위치는 그 사이 칸도 넣는다. */
	private static Set<String> offRoadCells(List<List<AcceptedSegmentPoint>> segments, Set<MatchPoint> offRoad) {
		List<List<AcceptedSegmentPoint>> runs = new ArrayList<>();
		for (List<AcceptedSegmentPoint> segment : segments) {
			List<AcceptedSegmentPoint> run = new ArrayList<>();
			for (AcceptedSegmentPoint point : segment) {
				if (offRoad.contains(toMatchPoint(point))) {
					run.add(point);
				}
				else {
					runs.add(run);
					run = new ArrayList<>();
				}
			}
			runs.add(run);
		}
		return Geohash.collectVisitedCells(runs);
	}

	private ByteBuffer recall(String sessionKey) {
		synchronized (this.remembered) {
			return this.remembered.get(sessionKey);
		}
	}

	/** 저장이 취소됐는데 기억하면 다음에 건너뛰게 되므로 커밋된 뒤에 적는다. */
	private void rememberAfterCommit(String sessionKey, ByteBuffer hash) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				synchronized (RoadFootprintCalculator.this.remembered) {
					RoadFootprintCalculator.this.remembered.put(sessionKey, hash);
				}
			}
		});
	}

	private static ByteBuffer hash(String version, PublicTrack open, Set<String> hiddenCells) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(version.getBytes(StandardCharsets.UTF_8));
			for (List<AcceptedSegmentPoint> segment : open.segments()) {
				ByteBuffer bytes = ByteBuffer.allocate(4 + segment.size() * 32).putInt(segment.size());
				for (AcceptedSegmentPoint point : segment) {
					bytes.putDouble(point.lat())
						.putDouble(point.lng())
						.putDouble(point.accuracyM())
						.putLong(point.recordedAt().toInstant().toEpochMilli());
				}
				digest.update(bytes.array());
			}
			hiddenCells.forEach((cell) -> digest.update(cell.getBytes(StandardCharsets.UTF_8)));
			return ByteBuffer.wrap(digest.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * @param pieceIds 확실히 지나갔고 공개해도 되는 조각
	 * @param offRoadCells 길 밖이거나 길 자료가 없는 자리의 칸
	 */
	public record Footprint(String roadVersion, Set<String> pieceIds, Set<String> offRoadCells) {
	}

}
