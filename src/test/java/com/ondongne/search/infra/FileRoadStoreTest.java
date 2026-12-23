package com.ondongne.search.infra;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.TrackEvaluator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 길 자료 파일 읽기 검증 (008 contracts/road-data.md 4장).
 */
@DisplayName("길 자료 파일 읽기")
@ExtendWith(OutputCaptureExtension.class)
class FileRoadStoreTest {

	private static final double LAT = 37.5006;

	private static final double LNG = 127.0364;

	/** 원본에는 있던 지하 통로와 계단, 주차장 통로. 자동차 전용과 출입 제한 길은 원본에 없어 변환 도구 시험에서 본다. */
	private static final List<Long> EXCLUDED_WAYS = List.of(435321848L, 435321850L, 435321857L, 636898116L, 836755634L);

	@TempDir
	Path dir;

	@Test
	@DisplayName("설정이 비어 있으면 표본을 읽고, 기본 목격 지점 둘레 500m가 모두 들어 있다")
	void readsTheSampleByDefault() {
		FileRoadStore store = store("");

		assertThat(store.version()).contains("20261223-1");
		assertThat(store.covers(LAT, LNG)).isTrue();
		assertThat(store.covers(LAT + 0.0045, LNG)).isTrue();
		assertThat(store.covers(LAT - 0.0045, LNG)).isTrue();
		assertThat(store.covers(LAT, LNG + 0.0056)).isTrue();
		assertThat(store.covers(LAT, LNG - 0.0056)).isTrue();

		List<RoadPiece> near = store.findNear(LAT, LNG, 500);
		assertThat(near).hasSizeGreaterThan(1000).isSortedAccordingTo(java.util.Comparator.comparing(RoadPiece::id));
		assertThat(near.stream().map(RoadPiece::kind).collect(Collectors.toSet())).containsExactlyInAnyOrder(Kind.values());
		assertThat(near).allSatisfy((piece) -> {
			assertThat(lengthOf(piece)).isLessThan(22);
			assertThat(piece.id()).hasSizeLessThanOrEqualTo(40);
			if (piece.kind() != Kind.LINK) {
				assertThat(piece.representativeId()).isNull();
			}
		});
		assertThat(store.findNear(LAT, LNG, 50)).hasSizeLessThan(near.size());
	}

	@Test
	@DisplayName("bbox 밖은 자료 없음이다")
	void outsideTheBoundingBoxIsNotCovered() {
		FileRoadStore store = store("");

		// 같은 14단계 칸이지만 표본 범위의 서쪽 밖
		assertThat(store.covers(LAT, 127.0300)).isFalse();
		assertThat(store.covers(35.1, 129.0)).isFalse();
		assertThat(store.findNear(35.1, 129.0, 500)).isEmpty();
	}

	@Test
	@DisplayName("걸을 수 없는 길은 표본에 없다")
	void sampleLeavesOutRoadsNobodyCanWalk() {
		Set<Long> streets = store("").findNear(LAT, LNG, 900).stream().map(RoadPiece::streetId).collect(Collectors.toSet());

		assertThat(streets).isNotEmpty().doesNotContainAnyElementsOf(EXCLUDED_WAYS);
	}

	@Test
	@DisplayName("깨진 칸은 그 칸만 자료 없음이고, 로그에 칸 번호가 남지 않는다")
	void brokenTileOnlyLosesThatTile(CapturedOutput output) throws IOException {
		// 14단계에서 이웃한 두 칸. 경계는 경도 127.045쯤이다
		manifest("[127.03,37.49,127.06,37.51]");
		Files.createDirectories(this.dir.resolve("14/13973"));
		Files.writeString(this.dir.resolve("14/13973/6348.json.gz"), "gzip이 아님");
		tile("14/13974/6348.json.gz", """
				{"pieces":[{"i":"1-0","k":"A","a":"n1","b":"n2","s":1,"p":[[37.50000,127.05000],[37.50010,127.05000]]}]}
				""");
		FileRoadStore store = store(this.dir.toString());

		assertThat(store.version()).contains("20260101-1");
		assertThat(store.covers(37.5, 127.0364)).isFalse();
		assertThat(store.findNear(37.5, 127.0364, 100)).isEmpty();
		assertThat(store.covers(37.5, 127.05)).isTrue();
		assertThat(store.findNear(37.5, 127.05, 100)).extracting(RoadPiece::id).containsExactly("1-0");
		assertThat(output).contains("길 자료").doesNotContain("13973").doesNotContain("6348");
	}

	@Test
	@DisplayName("디렉터리를 읽지 못하면 표본으로, 표본도 없으면 자료 없이 뜬다")
	void fallsBackToTheSampleThenToNothing(CapturedOutput output) {
		assertThat(store(this.dir.resolve("없는곳").toString()).version()).contains("20261223-1");
		assertThat(output).contains("WARN");

		FileRoadStore empty = new FileRoadStore(properties(""), JsonMapper.builder().build(), "roads/none/");
		assertThat(empty.version()).isEmpty();
		assertThat(empty.covers(LAT, LNG)).isFalse();
		assertThat(empty.findNear(LAT, LNG, 500)).isEmpty();
	}

	private void manifest(String bbox) throws IOException {
		Files.writeString(this.dir.resolve("manifest.json"),
				"{\"roadVersion\":\"20260101-1\",\"zoom\":14,\"bbox\":" + bbox + ",\"tileCount\":2}");
	}

	private void tile(String name, String json) throws IOException {
		Path file = this.dir.resolve(name);
		Files.createDirectories(file.getParent());
		try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
			out.write(json.getBytes(StandardCharsets.UTF_8));
		}
	}

	private static FileRoadStore store(String dir) {
		return new FileRoadStore(properties(dir), JsonMapper.builder().build());
	}

	private static RoadProperties properties(String dir) {
		RoadProperties properties = new RoadProperties();
		properties.getRoads().setDir(dir);
		return properties;
	}

	private static double lengthOf(RoadPiece piece) {
		double sum = 0;
		for (int i = 1; i < piece.path().size(); i++) {
			RoadPiece.Point a = piece.path().get(i - 1);
			RoadPiece.Point b = piece.path().get(i);
			sum += TrackEvaluator.haversineMeters(a.lat(), a.lng(), b.lat(), b.lng());
		}
		return sum;
	}

}
