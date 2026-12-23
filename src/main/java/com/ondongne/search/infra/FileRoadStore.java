package com.ondongne.search.infra;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 길 자료 파일을 필요한 칸만 읽는다 (008 contracts/road-data.md). 설정한 디렉터리, 역삼동 표본, 자료 없음 순서다.
 *
 * <p>로그에 칸 번호를 남기지 않는다. 경보와 함께 보면 목격 지점을 짐작할 수 있다.
 */
@Component
public class FileRoadStore implements RoadStore {

	private static final Logger log = LoggerFactory.getLogger(FileRoadStore.class);

	private static final String SAMPLE = "roads/sample/";

	private static final int ZOOM = 14;

	private static final int MAX_TILES = 64;

	private static final int MAX_VERSION_LENGTH = 20;

	private static final double M_PER_DEG = Math.toRadians(1) * 6_371_000.0;

	/** 조각 길이가 20m 이하라 가운데 점에서 이만큼 안에 전체가 들어온다. */
	private static final double PIECE_REACH_M = 12;

	/** {@link #findByIds}에서 자리와 조각이 떨어져 있을 수 있는 거리. */
	private static final double AROUND_M = 100;

	private final JsonMapper jsonMapper;

	private final Source source;

	private final Manifest manifest;

	/** 최근에 쓴 칸. 파일이 없거나 깨진 칸도 비어 있음으로 기억해 다시 읽지 않는다. */
	private final Map<Tile, Optional<List<Located>>> tiles = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Tile, Optional<List<Located>>> eldest) {
			return size() > MAX_TILES;
		}
	};

	@Autowired
	public FileRoadStore(RoadProperties properties, JsonMapper jsonMapper) {
		this(properties, jsonMapper, SAMPLE);
	}

	FileRoadStore(RoadProperties properties, JsonMapper jsonMapper, String samplePath) {
		this.jsonMapper = jsonMapper;
		String dir = properties.getRoads().getDir();
		Source chosen = null;
		Manifest found = null;
		if (dir != null && !dir.isBlank()) {
			chosen = (name) -> Files.newInputStream(Path.of(dir.strip()).resolve(name));
			found = readManifest(chosen, "ondongne.roads.dir");
		}
		if (found == null) {
			chosen = (name) -> new ClassPathResource(samplePath + name).getInputStream();
			found = readManifest(chosen, "표본");
		}
		this.source = chosen;
		this.manifest = found;
		if (found == null) {
			log.warn("길 자료가 없어 모든 경보를 네모 칸으로 보여 준다");
		}
		else {
			log.info("길 자료를 읽었다: roadVersion={}", found.roadVersion());
		}
	}

	@Override
	public Optional<String> version() {
		return Optional.ofNullable(this.manifest).map(Manifest::roadVersion);
	}

	@Override
	public boolean covers(double lat, double lng) {
		return this.manifest != null && this.manifest.contains(lat, lng) && load(Tile.of(lat, lng)).isPresent();
	}

	@Override
	public List<RoadPiece> findNear(double lat, double lng, double radiusM) {
		if (this.manifest == null) {
			return List.of();
		}
		double reach = radiusM + PIECE_REACH_M;
		double metersPerLng = M_PER_DEG * Math.cos(Math.toRadians(lat));
		double dLat = reach / M_PER_DEG;
		double dLng = reach / metersPerLng;
		Tile northWest = Tile.of(lat + dLat, lng - dLng);
		Tile southEast = Tile.of(lat - dLat, lng + dLng);

		List<RoadPiece> found = new ArrayList<>();
		for (int x = northWest.x(); x <= southEast.x(); x++) {
			for (int y = northWest.y(); y <= southEast.y(); y++) {
				for (Located entry : load(new Tile(x, y)).orElse(List.of())) {
					if (Math.abs(entry.midLat() - lat) <= dLat && Math.abs(entry.midLng() - lng) <= dLng
							&& distanceM(entry.piece(), lat, lng, metersPerLng) <= radiusM) {
						found.add(entry.piece());
					}
				}
			}
		}
		found.sort(Comparator.comparing(RoadPiece::id));
		return found;
	}

	@Override
	public Map<String, RoadPiece> findByIds(Collection<String> ids, Collection<Point> around) {
		Map<String, RoadPiece> found = new HashMap<>();
		if (this.manifest == null || ids.isEmpty()) {
			return found;
		}
		Set<Tile> near = new LinkedHashSet<>();
		for (Point point : around) {
			double dLat = AROUND_M / M_PER_DEG;
			double dLng = dLat / Math.cos(Math.toRadians(point.lat()));
			near.add(Tile.of(point.lat() + dLat, point.lng() - dLng));
			near.add(Tile.of(point.lat() + dLat, point.lng() + dLng));
			near.add(Tile.of(point.lat() - dLat, point.lng() - dLng));
			near.add(Tile.of(point.lat() - dLat, point.lng() + dLng));
		}
		Set<String> wanted = Set.copyOf(ids);
		for (Tile tile : near) {
			for (Located entry : load(tile).orElse(List.of())) {
				if (wanted.contains(entry.piece().id())) {
					found.put(entry.piece().id(), entry.piece());
				}
			}
		}
		return found;
	}

	private static double distanceM(RoadPiece piece, double lat, double lng, double metersPerLng) {
		double best = Double.POSITIVE_INFINITY;
		List<Point> path = piece.path();
		for (int i = 1; i < path.size(); i++) {
			double x1 = (path.get(i - 1).lng() - lng) * metersPerLng;
			double y1 = (path.get(i - 1).lat() - lat) * M_PER_DEG;
			double dx = (path.get(i).lng() - lng) * metersPerLng - x1;
			double dy = (path.get(i).lat() - lat) * M_PER_DEG - y1;
			double squared = dx * dx + dy * dy;
			double t = (squared == 0) ? 0 : Math.max(0, Math.min(1, -(x1 * dx + y1 * dy) / squared));
			best = Math.min(best, Math.hypot(x1 + dx * t, y1 + dy * t));
		}
		return best;
	}

	private Manifest readManifest(Source from, String name) {
		try (InputStream in = from.open("manifest.json")) {
			JsonNode node = this.jsonMapper.readTree(in);
			String version = node.path("roadVersion").asString("");
			JsonNode bbox = node.path("bbox");
			if (version.isBlank() || version.length() > MAX_VERSION_LENGTH || node.path("zoom").asInt(0) != ZOOM
					|| bbox.size() != 4) {
				throw new IOException("manifest.json 모양이 다르다");
			}
			return new Manifest(version, bbox.get(0).asDouble(), bbox.get(1).asDouble(), bbox.get(2).asDouble(),
					bbox.get(3).asDouble());
		}
		catch (IOException | RuntimeException ex) {
			log.warn("길 자료를 읽지 못했다: source={}, error={}", name, ex.getClass().getSimpleName());
			return null;
		}
	}

	private Optional<List<Located>> load(Tile tile) {
		synchronized (this.tiles) {
			Optional<List<Located>> cached = this.tiles.get(tile);
			if (cached == null) {
				cached = readTile(tile);
				this.tiles.put(tile, cached);
			}
			return cached;
		}
	}

	private Optional<List<Located>> readTile(Tile tile) {
		try (InputStream in = this.source.open(ZOOM + "/" + tile.x() + "/" + tile.y() + ".json.gz");
				InputStream json = new GZIPInputStream(in)) {
			List<Located> entries = new ArrayList<>();
			for (JsonNode row : this.jsonMapper.readTree(json).required("pieces")) {
				entries.add(Located.of(toPiece(row)));
			}
			return Optional.of(List.copyOf(entries));
		}
		catch (NoSuchFileException | FileNotFoundException ex) {
			return Optional.empty();
		}
		catch (IOException | RuntimeException ex) {
			// 예외 글에 파일 경로가 들어갈 수 있어 종류만 남긴다
			log.warn("길 자료 칸 하나를 읽지 못해 그 칸만 자료 없음으로 본다: error={}", ex.getClass().getSimpleName());
			return Optional.empty();
		}
	}

	private static RoadPiece toPiece(JsonNode row) {
		Kind kind = switch (row.required("k").asString()) {
			case "A" -> Kind.ALLEY;
			case "O" -> Kind.OTHER;
			case "L" -> Kind.LINK;
			default -> throw new IllegalArgumentException("모르는 길 종류");
		};
		List<Point> path = new ArrayList<>();
		for (JsonNode point : row.required("p")) {
			path.add(new Point(point.required(0).asDouble(), point.required(1).asDouble()));
		}
		return new RoadPiece(row.required("i").asString(), kind, row.required("a").asString(),
				row.required("b").asString(), row.required("s").asLong(), row.path("r").asString(null), path);
	}

	@FunctionalInterface
	private interface Source {

		InputStream open(String name) throws IOException;

	}

	private record Manifest(String roadVersion, double west, double south, double east, double north) {

		boolean contains(double lat, double lng) {
			return lat >= this.south && lat <= this.north && lng >= this.west && lng <= this.east;
		}

	}

	/** 웹 지도 14단계 칸. */
	private record Tile(int x, int y) {

		static Tile of(double lat, double lng) {
			int n = 1 << ZOOM;
			double radians = Math.toRadians(lat);
			double y = (1 - Math.log(Math.tan(radians) + 1 / Math.cos(radians)) / Math.PI) / 2;
			return new Tile((int) Math.floor((lng + 180) / 360 * n), (int) Math.floor(y * n));
		}

	}

	private record Located(RoadPiece piece, double midLat, double midLng) {

		static Located of(RoadPiece piece) {
			Point middle = piece.middle();
			return new Located(piece, middle.lat(), middle.lng());
		}

	}

}
