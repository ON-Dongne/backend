package com.ondongne.search.domain;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.ondongne.search.domain.TrackEvaluator.EvaluationResult;
import com.ondongne.search.domain.TrackEvaluator.RawPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-3 단위: TrackEvaluator의 오차 50m, 60초 단절 구간 분리, 15m/s 및 Δt==0 점프 제외, 도착 순서 무관 일관성을
 * 검증한다.
 */
@DisplayName("T-3 TrackEvaluator 경로 정합성 규칙")
class TrackEvaluatorTest {

	private static final OffsetDateTime BASE = OffsetDateTime.of(2026, 12, 21, 14, 20, 0, 0, ZoneOffset.ofHours(9));

	private final TrackEvaluator evaluator = new TrackEvaluator();

	@Test
	@DisplayName("50m 초과 제외 → 60초 이상 새 구간 분리(재개 후 튐 미잠김) → 15m/s 초과·Δt==0 점프 제외를 순서대로 적용한다")
	void filtersAccuracySplitsGapAndRejectsSpeedJump() {
		List<RawPoint> points = List.of(
				// p1: 시작점 (세그먼트 1)
				pt(1L, 1, 37.500000, 127.036000, 10.0, 0),
				// p2: 오차 50.1m -> REJECTED_ACCURACY (prevValid는 p1 유지)
				pt(2L, 2, 37.500900, 127.036000, 50.1, 10),
				// p3: 20초 뒤 북쪽으로 약 44.5m 이동, 오차 50.0m 경계 허용 -> ACCEPTED (세그먼트 1)
				pt(3L, 3, 37.500400, 127.036000, 50.0, 20),
				// p4: 25초(5초 차)에 약 333m 점프 (~66.7 m/s > 15 m/s) -> REJECTED_SPEED (prevValid는 p3)
				pt(4L, 4, 37.503400, 127.036000, 12.0, 25),
				// p5: p3과 동일 시각(Δt == 0ms)인데 좌표 이동 -> REJECTED_SPEED
				pt(5L, 5, 37.500500, 127.036000, 10.0, 20),
				// p6: p3 대비 정확히 60초 뒤(80초), 2km 점프해도 새 구간 2로 분리되며 직선 거리 합산 안 됨
				pt(6L, 6, 37.518400, 127.036000, 15.0, 80),
				// p7: p6 대비 10초 뒤 북쪽으로 약 44.5m 이동 -> 세그먼트 2 정상 누적 (연쇄 잠김 없음)
				pt(7L, 7, 37.518800, 127.036000, 15.0, 90));

		EvaluationResult result = this.evaluator.evaluate(points);

		assertThat(result.validPointCount()).isEqualTo(4);
		assertThat(result.lastClientSeq()).isEqualTo(7);
		assertThat(result.segments()).hasSize(2);
		assertThat(result.segments().get(0)).hasSize(2);
		assertThat(result.segments().get(1)).hasSize(2);

		// p1->p3 (44.48m) + p6->p7 (44.48m) ≈ 89m (2km 단절 거리는 절대 미합산)
		assertThat(result.distanceM()).isBetween(85, 95);

		assertThat(statusOf(result, 1)).isEqualTo(TrackFilterStatus.ACCEPTED);
		assertThat(segmentOf(result, 1)).isEqualTo(1);
		assertThat(statusOf(result, 2)).isEqualTo(TrackFilterStatus.REJECTED_ACCURACY);
		assertThat(segmentOf(result, 2)).isNull();
		assertThat(statusOf(result, 3)).isEqualTo(TrackFilterStatus.ACCEPTED);
		assertThat(segmentOf(result, 3)).isEqualTo(1);
		assertThat(statusOf(result, 4)).isEqualTo(TrackFilterStatus.REJECTED_SPEED);
		assertThat(statusOf(result, 5)).isEqualTo(TrackFilterStatus.REJECTED_SPEED);
		assertThat(statusOf(result, 6)).isEqualTo(TrackFilterStatus.ACCEPTED);
		assertThat(segmentOf(result, 6)).isEqualTo(2);
		assertThat(statusOf(result, 7)).isEqualTo(TrackFilterStatus.ACCEPTED);
		assertThat(segmentOf(result, 7)).isEqualTo(2);
	}

	@Test
	@DisplayName("입력 순서가 뒤섞여 도착해도 정렬 기준 결과가 완전히 같다")
	void producesIdenticalResultRegardlessOfArrivalOrder() {
		RawPoint a = pt(1L, 1, 37.500000, 127.036000, 10.0, 0);
		RawPoint b = pt(2L, 2, 37.500300, 127.036000, 10.0, 10);
		RawPoint c = pt(3L, 3, 37.500600, 127.036000, 10.0, 20);
		RawPoint d = pt(4L, 4, 37.505000, 127.036000, 10.0, 90);

		EvaluationResult inOrder = this.evaluator.evaluate(List.of(a, b, c, d));
		EvaluationResult outOfOrder = this.evaluator.evaluate(List.of(d, b, a, c));

		assertThat(outOfOrder.distanceM()).isEqualTo(inOrder.distanceM());
		assertThat(outOfOrder.validPointCount()).isEqualTo(inOrder.validPointCount());
		assertThat(outOfOrder.segments()).isEqualTo(inOrder.segments());
	}

	@Test
	@DisplayName("15m/s 경계: 10초에 149.0m(14.9m/s)는 받아들이고 151.2m(15.1m/s)는 제외한다")
	void speedBoundaryAroundFifteenMetersPerSecond() {
		// 경도가 같으면 거리 = R × Δ위도(rad). 0.00134° ≈ 149.0m, 0.00136° ≈ 151.2m
		EvaluationResult under = this.evaluator.evaluate(List.of(pt(1L, 1, 37.500000, 127.036000, 10.0, 0),
				pt(2L, 2, 37.501340, 127.036000, 10.0, 10)));
		EvaluationResult over = this.evaluator.evaluate(List.of(pt(1L, 1, 37.500000, 127.036000, 10.0, 0),
				pt(2L, 2, 37.501360, 127.036000, 10.0, 10)));

		assertThat(statusOf(under, 2)).isEqualTo(TrackFilterStatus.ACCEPTED);
		assertThat(under.distanceM()).isEqualTo(149);
		assertThat(statusOf(over, 2)).isEqualTo(TrackFilterStatus.REJECTED_SPEED);
		assertThat(over.distanceM()).isZero();
	}

	private static RawPoint pt(long id, int seq, double lat, double lng, double acc, long plusSeconds) {
		return new RawPoint(id, seq, lat, lng, acc, BASE.plusSeconds(plusSeconds));
	}

	private static TrackFilterStatus statusOf(EvaluationResult result, int seq) {
		return result.points().stream().filter((p) -> p.clientSeq() == seq).findFirst().orElseThrow().filterStatus();
	}

	private static Integer segmentOf(EvaluationResult result, int seq) {
		return result.points().stream().filter((p) -> p.clientSeq() == seq).findFirst().orElseThrow().segmentNo();
	}

}
