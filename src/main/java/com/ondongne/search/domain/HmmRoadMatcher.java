package com.ondongne.search.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.ondongne.search.config.RoadProperties;
import com.ondongne.search.config.RoadProperties.Footprint;
import com.ondongne.search.domain.RoadPiece.Kind;

import org.springframework.stereotype.Component;

/**
 * 앞뒤 위치를 함께 봐서 길마다 지나갔을 확률을 구하고, 확실한 길만 돌려준다 (008 research.md 3장, HMM 앞뒤 확률).
 *
 * <p>헷갈리면 칠하지 않는다. 걸은 길이 덜 나오는 쪽이 안 걸은 길을 칠하는 쪽보다 낫다(FR-009).
 */
@Component
public class HmmRoadMatcher implements RoadMatcher {

	/** 이 거리 안의 길만 후보로 본다. */
	private static final double CANDIDATE_RADIUS_M = 45;

	private static final int MAX_CANDIDATES = 14;

	/** 길 밖 상태는 길에서 이만큼 떨어진 것처럼 친다. */
	private static final double OFF_ROAD_M = 30;

	private static final double OFF_ROAD_CONFIDENCE = 0.9;

	/** 휴대폰이 알려 주는 정확도 값은 실제 오차의 약 1.5배로 본다. */
	private static final double ACCURACY_PER_ERROR = 1.5;

	private static final double MIN_ERROR_M = 5;

	/** 이어진 오차는 서로 닮아서 위치 하나하나를 온전한 근거로 치지 않는다. 크면 나란한 옆 골목을 쉽게 확신한다. */
	private static final double EVIDENCE_WEIGHT = 0.15;

	/** 길을 따라간 거리와 직선 거리의 차이를 이만큼까지 자연스럽게 본다. */
	private static final double DETOUR_M = 6;

	private static final double STAY_OFF_ROAD = -0.2;

	private static final double SWITCH_OFF_ROAD = -3;

	private static final double UNREACHABLE = -1000;

	/** 두 위치 사이로 찾아볼 길의 최대 길이. */
	private static final double MAX_ROUTE_M = 120;

	/** 이보다 멀리 떨어진 두 위치 사이는 어느 길로 갔는지 알 수 없어 잇지 않는다. */
	private static final double MAX_STEP_M = 50;

	private static final Duration MAX_GAP = Duration.ofSeconds(60);

	/** 조각 하나를 지나간 확률은 이만큼 이어진 위치에서 모은다. */
	private static final int WINDOW = 8;

	private static final int MIN_POINTS = 4;

	/** 길 하나에서 칠한 길이가 이보다 짧으면 근거가 위치 한두 개뿐이다. */
	private static final double MIN_STREET_M = 12;

	/** 끝이 이어졌다고 볼 틈. 다른 길과는 도로 폭만큼 떨어질 수 있다. */
	private static final double SAME_STREET_JOIN_M = 1;

	private static final double ALLEY_JOIN_M = 13;

	private static final double BIG_ROAD_JOIN_M = 24;

	/** 확률이 e^-12보다 작은 경우는 셈에서 뺀다. */
	private static final double NEGLIGIBLE = -12;

	private final double maxAccuracyM;

	private final double minStepM;

	private final double confidence;

	private final double minBranchM;

	public HmmRoadMatcher(RoadProperties properties) {
		Footprint footprint = properties.getFootprint();
		this.maxAccuracyM = footprint.getMaxAccuracyM();
		this.minStepM = footprint.getMinStepM();
		this.confidence = footprint.getConfidence();
		this.minBranchM = footprint.getMinBranchM();
	}

	@Override
	public MatchResult match(List<List<MatchPoint>> segments, RoadStore roads) {
		Set<String> pieceIds = new TreeSet<>();
		List<MatchPoint> offRoad = new ArrayList<>();
		List<List<MatchPoint>> loose = new ArrayList<>();
		for (List<MatchPoint> segment : segments) {
			State[] states = new State[segment.size()];
			for (List<Integer> chain : chains(segment, roads, states)) {
				matchChain(segment, chain, roads, states, pieceIds);
			}
			for (int i = 0; i < states.length; i++) {
				if (states[i] == State.OFF_ROAD) {
					offRoad.add(segment.get(i));
				}
			}
			collectLoose(segment, states, loose);
		}
		return new MatchResult(Collections.unmodifiableSet(pieceIds), List.copyOf(offRoad), List.copyOf(loose));
	}

	/**
	 * 맞추기에 쓸 위치만 골라 이어진 묶음으로 나눈다. 쓰지 않는 위치는 {@code states}에 바로 적는다.
	 */
	private List<List<Integer>> chains(List<MatchPoint> segment, RoadStore roads, State[] states) {
		List<List<Integer>> chains = new ArrayList<>();
		List<Integer> chain = new ArrayList<>();
		MatchPoint lastAccurate = null;
		for (int i = 0; i < segment.size(); i++) {
			MatchPoint point = segment.get(i);
			if (!roads.covers(point.lat(), point.lng())) {
				states[i] = State.OFF_ROAD;
				chain = closeChain(chains, chain);
				continue;
			}
			if (point.accuracyM() > this.maxAccuracyM) {
				states[i] = State.INACCURATE;
				continue;
			}
			boolean longGap = lastAccurate != null
					&& Duration.between(lastAccurate.recordedAt(), point.recordedAt()).compareTo(MAX_GAP) >= 0;
			lastAccurate = point;
			if (longGap) {
				chain = closeChain(chains, chain);
			}
			if (!chain.isEmpty()) {
				MatchPoint previous = segment.get(chain.get(chain.size() - 1));
				double moved = TrackEvaluator.haversineMeters(previous.lat(), previous.lng(), point.lat(), point.lng());
				if (moved < this.minStepM) {
					states[i] = State.STANDING;
					continue;
				}
				if (moved > MAX_STEP_M) {
					chain = closeChain(chains, chain);
				}
			}
			chain.add(i);
		}
		closeChain(chains, chain);
		return chains;
	}

	private static List<Integer> closeChain(List<List<Integer>> chains, List<Integer> chain) {
		if (!chain.isEmpty()) {
			chains.add(chain);
		}
		return new ArrayList<>();
	}

	private void matchChain(List<MatchPoint> segment, List<Integer> chain, RoadStore roads, State[] states,
			Set<String> pieceIds) {
		List<MatchPoint> points = chain.stream().map(segment::get).toList();
		LocalRoads local = new LocalRoads(points, roads);
		int n = points.size();

		Candidate[][] candidates = new Candidate[n][];
		for (int t = 0; t < n; t++) {
			candidates[t] = candidates(local, points.get(t));
		}
		double[][][] transitions = new double[Math.max(0, n - 1)][][];
		for (int t = 0; t < n - 1; t++) {
			transitions[t] = transitions(local, points, candidates, t);
		}
		double[][] forward = forward(candidates, transitions);
		double[][] backward = backward(candidates, transitions);
		double total = logSum(forward[n - 1]);

		Set<Integer> painted = Set.of();
		if (n >= MIN_POINTS) {
			painted = paint(local, confidentPieces(local, candidates, transitions, forward, backward, total));
			for (int piece : painted) {
				if (local.pieces[piece].kind() != Kind.LINK) {
					pieceIds.add(local.pieces[piece].id());
				}
			}
		}
		for (int t = 0; t < n; t++) {
			double onPainted = 0;
			for (int c = 0; c < candidates[t].length; c++) {
				double probability = Math.exp(forward[t][c] + backward[t][c] - total);
				Candidate candidate = candidates[t][c];
				if (candidate.isOffRoad()) {
					if (probability > OFF_ROAD_CONFIDENCE) {
						states[chain.get(t)] = State.OFF_ROAD;
					}
				}
				else if (painted.contains(local.counted[candidate.piece()])) {
					onPainted += probability;
				}
			}
			if (states[chain.get(t)] == null) {
				states[chain.get(t)] = (onPainted >= 0.5) ? State.ON_PAINTED : State.UNSURE;
			}
		}
	}

	private static Candidate[] candidates(LocalRoads local, MatchPoint point) {
		double error = Math.max(MIN_ERROR_M, point.accuracyM() / ACCURACY_PER_ERROR);
		List<Candidate> found = local.near(local.x(point.lng()), local.y(point.lat()), error);
		found.sort((a, b) -> (a.score() != b.score()) ? Double.compare(b.score(), a.score())
				: Integer.compare(a.piece(), b.piece()));
		List<Candidate> chosen = new ArrayList<>(found.subList(0, Math.min(MAX_CANDIDATES, found.size())));
		chosen.add(new Candidate(Candidate.OFF_ROAD, 0, score(OFF_ROAD_M, error)));
		return chosen.toArray(Candidate[]::new);
	}

	private static double score(double distanceM, double errorM) {
		return -EVIDENCE_WEIGHT * distanceM * distanceM / (2 * errorM * errorM);
	}

	private static double[][] transitions(LocalRoads local, List<MatchPoint> points, Candidate[][] candidates, int t) {
		MatchPoint a = points.get(t);
		MatchPoint b = points.get(t + 1);
		double straight = Math.hypot(local.x(b.lng()) - local.x(a.lng()), local.y(b.lat()) - local.y(a.lat()));
		double[][] scores = new double[candidates[t].length][candidates[t + 1].length];
		for (int i = 0; i < scores.length; i++) {
			for (int j = 0; j < scores[i].length; j++) {
				Candidate from = candidates[t][i];
				Candidate to = candidates[t + 1][j];
				if (from.isOffRoad() || to.isOffRoad()) {
					scores[i][j] = (from.isOffRoad() && to.isOffRoad()) ? STAY_OFF_ROAD : SWITCH_OFF_ROAD;
				}
				else {
					double route = local.route(from, to, null);
					scores[i][j] = Double.isInfinite(route) ? UNREACHABLE : -Math.abs(route - straight) / DETOUR_M;
				}
			}
		}
		return scores;
	}

	private static double[][] forward(Candidate[][] candidates, double[][][] transitions) {
		double[][] forward = new double[candidates.length][];
		forward[0] = Arrays.stream(candidates[0]).mapToDouble(Candidate::score).toArray();
		for (int t = 1; t < candidates.length; t++) {
			forward[t] = new double[candidates[t].length];
			double[] sums = new double[candidates[t - 1].length];
			for (int j = 0; j < forward[t].length; j++) {
				for (int i = 0; i < sums.length; i++) {
					sums[i] = forward[t - 1][i] + transitions[t - 1][i][j];
				}
				forward[t][j] = logSum(sums) + candidates[t][j].score();
			}
		}
		return forward;
	}

	private static double[][] backward(Candidate[][] candidates, double[][][] transitions) {
		int n = candidates.length;
		double[][] backward = new double[n][];
		backward[n - 1] = new double[candidates[n - 1].length];
		for (int t = n - 2; t >= 0; t--) {
			backward[t] = new double[candidates[t].length];
			double[] sums = new double[candidates[t + 1].length];
			for (int i = 0; i < backward[t].length; i++) {
				for (int j = 0; j < sums.length; j++) {
					sums[j] = transitions[t][i][j] + candidates[t + 1][j].score() + backward[t + 1][j];
				}
				backward[t][i] = logSum(sums);
			}
		}
		return backward;
	}

	private static double logSum(double[] values) {
		double max = Arrays.stream(values).max().orElse(Double.NEGATIVE_INFINITY);
		double sum = 0;
		for (double value : values) {
			sum += Math.exp(value - max);
		}
		return max + Math.log(sum);
	}

	/**
	 * 지나간 확률이 기준을 넘은 조각. 가는 방향마다 따로 모아, 반쯤 의심스러운 길을 들어갔다 나온 것이 확실한 한 번으로
	 * 합쳐지지 않게 한다.
	 */
	private Set<Integer> confidentPieces(LocalRoads local, Candidate[][] candidates, double[][][] transitions,
			double[][] forward, double[][] backward, double total) {
		Map<Integer, double[]> passed = new HashMap<>();
		int steps = transitions.length;
		Set<Integer> crossed = new HashSet<>();
		for (int t = 0; t < steps; t++) {
			for (int i = 0; i < candidates[t].length; i++) {
				for (int j = 0; j < candidates[t + 1].length; j++) {
					if (candidates[t][i].isOffRoad() || candidates[t + 1][j].isOffRoad()) {
						continue;
					}
					double log = forward[t][i] + transitions[t][i][j] + candidates[t + 1][j].score()
							+ backward[t + 1][j] - total;
					if (log <= NEGLIGIBLE || transitions[t][i][j] == UNREACHABLE) {
						continue;
					}
					crossed.clear();
					local.route(candidates[t][i], candidates[t + 1][j], crossed);
					for (int key : crossed) {
						passed.computeIfAbsent(key, (ignored) -> new double[steps])[t] += Math.exp(log);
					}
				}
			}
		}
		Set<Integer> confident = new TreeSet<>();
		passed.forEach((key, probabilities) -> {
			double sum = 0;
			for (int t = 0; t < steps; t++) {
				sum += probabilities[t] - ((t >= WINDOW) ? probabilities[t - WINDOW] : 0);
				if (sum >= this.confidence) {
					confident.add(key / 2);
					return;
				}
			}
		});
		return confident;
	}

	/** 갈림길에서 스친 옆 길, 모퉁이에서 한 조각 더 나간 끝, 아주 짧은 길을 차례로 뺀다. */
	private Set<Integer> paint(LocalRoads local, Set<Integer> confident) {
		Set<Integer> branches = dropShortBranches(local, confident);

		Set<Integer> joined = new TreeSet<>();
		for (int piece : branches) {
			if (isJoined(local, branches, piece, local.nodeA[piece], local.nodeB[piece])
					&& isJoined(local, branches, piece, local.nodeB[piece], local.nodeA[piece])) {
				joined.add(piece);
			}
		}

		Map<Long, Double> lengthByStreet = new HashMap<>();
		for (int piece : joined) {
			lengthByStreet.merge(local.pieces[piece].streetId(), local.length[piece], Double::sum);
		}
		joined.removeIf((piece) -> lengthByStreet.get(local.pieces[piece].streetId()) < MIN_STREET_M);
		return joined;
	}

	private Set<Integer> dropShortBranches(LocalRoads local, Set<Integer> confident) {
		Set<Integer> kept = new TreeSet<>();
		Set<Integer> left = new TreeSet<>(confident);
		while (!left.isEmpty()) {
			int first = left.iterator().next();
			left.remove(first);
			List<Integer> branch = new ArrayList<>(List.of(first));
			Map<Integer, Integer> nodeUses = new HashMap<>();
			double length = 0;
			for (int head = 0; head < branch.size(); head++) {
				int piece = branch.get(head);
				length += local.length[piece];
				for (int node : new int[] { local.nodeA[piece], local.nodeB[piece] }) {
					nodeUses.merge(node, 1, Integer::sum);
					for (int next : local.piecesAt(node)) {
						if (local.pieces[next].streetId() == local.pieces[piece].streetId() && left.remove(next)) {
							branch.add(next);
						}
					}
				}
			}
			long touching = nodeUses.entrySet()
				.stream()
				.filter((use) -> use.getValue() == 1)
				.filter((use) -> local.piecesAt(use.getKey())
					.stream()
					.anyMatch((other) -> confident.contains(other) && !branch.contains(other)))
				.count();
			if (length >= this.minBranchM || touching >= 2) {
				kept.addAll(branch);
			}
		}
		return kept;
	}

	/**
	 * 조각의 {@code end} 쪽이 다른 간 길로 이어지는지. 반대쪽 끝에 더 가까운 길은 치지 않는다. 그러지 않으면 모퉁이에서
	 * 곧장 더 나간 조각이 바로 뒤의 모퉁이와 이어진 것처럼 보인다.
	 */
	private static boolean isJoined(LocalRoads local, Set<Integer> painted, int piece, int end, int otherEnd) {
		for (int other : painted) {
			if (other == piece) {
				continue;
			}
			double limit = SAME_STREET_JOIN_M;
			if (local.pieces[other].streetId() != local.pieces[piece].streetId()) {
				limit = (local.pieces[other].kind() == Kind.OTHER || local.pieces[piece].kind() == Kind.OTHER)
						? BIG_ROAD_JOIN_M : ALLEY_JOIN_M;
			}
			for (int node : new int[] { local.nodeA[other], local.nodeB[other] }) {
				double distance = local.nodeDistance(end, node);
				if (distance <= limit && distance < local.nodeDistance(otherEnd, node)) {
					return true;
				}
			}
		}
		return false;
	}

	/** 간 길로 설명되지 않는 위치를 이어진 묶음으로 모은다. 선이 끊겨 보이지 않게 앞뒤의 간 길 위치 하나씩을 붙인다. */
	private static void collectLoose(List<MatchPoint> segment, State[] states, List<List<MatchPoint>> loose) {
		List<MatchPoint> run = new ArrayList<>();
		MatchPoint lastPainted = null;
		boolean sawUnpainted = false;
		for (int i = 0; i < states.length; i++) {
			switch (states[i]) {
				case STANDING -> {
				}
				case ON_PAINTED -> {
					if (sawUnpainted) {
						run.add(segment.get(i));
						loose.add(List.copyOf(run));
					}
					run.clear();
					sawUnpainted = false;
					lastPainted = segment.get(i);
				}
				case INACCURATE, OFF_ROAD, UNSURE -> {
					if (run.isEmpty() && lastPainted != null) {
						run.add(lastPainted);
					}
					run.add(segment.get(i));
					// 앞뒤가 모두 간 길이면 흔들린 위치는 튄 것으로 본다
					sawUnpainted |= states[i] != State.INACCURATE;
				}
			}
		}
		if (!run.isEmpty()) {
			loose.add(List.copyOf(run));
		}
	}

	private enum State {

		/** 바로 앞 위치에서 거의 움직이지 않음. */
		STANDING,
		/** 정확도 값이 커서 쓰지 않음. */
		INACCURATE, OFF_ROAD, ON_PAINTED, UNSURE

	}

	/**
	 * @param piece {@link LocalRoads#pieces}의 자리. {@link #OFF_ROAD}면 길 밖
	 * @param along 조각의 A 끝에서 잰 거리
	 */
	private record Candidate(int piece, double along, double score) {

		static final int OFF_ROAD = -1;

		boolean isOffRoad() {
			return this.piece == OFF_ROAD;
		}

	}

	/** 걸은 자리 둘레의 길을 m 좌표로 옮겨 이어 둔 것. 묶음 하나를 맞추는 동안만 쓴다. */
	private static final class LocalRoads {

		private static final double M_PER_DEG = Math.toRadians(1) * 6_371_000.0;

		/** 이만큼 움직일 때마다 둘레의 길을 새로 읽는다. */
		private static final double FETCH_STEP_M = 80;

		private static final double FETCH_RADIUS_M = CANDIDATE_RADIUS_M + MAX_ROUTE_M + FETCH_STEP_M + 40;

		private final double originLat;

		private final double originLng;

		private final double metersPerLng;

		final RoadPiece[] pieces;

		/** 조각마다 대신 세는 조각의 자리. 겹친 길이 아니면 자기 자신이다. */
		final int[] counted;

		/** 대신 세는 조각과 방향이 반대인지. */
		private final boolean[] reversed;

		final double[] length;

		final int[] nodeA;

		final int[] nodeB;

		private final double[][] xs;

		private final double[][] ys;

		private final List<double[]> nodes = new ArrayList<>();

		private final List<List<Integer>> piecesByNode = new ArrayList<>();

		private final Map<Integer, Reach> reaches = new HashMap<>();

		LocalRoads(List<MatchPoint> points, RoadStore roads) {
			this.originLat = points.get(0).lat();
			this.originLng = points.get(0).lng();
			this.metersPerLng = M_PER_DEG * Math.cos(Math.toRadians(this.originLat));
			this.pieces = fetch(points, roads).toArray(RoadPiece[]::new);

			int n = this.pieces.length;
			this.counted = new int[n];
			this.reversed = new boolean[n];
			this.length = new double[n];
			this.nodeA = new int[n];
			this.nodeB = new int[n];
			this.xs = new double[n][];
			this.ys = new double[n][];
			Map<String, Integer> nodeIndex = new HashMap<>();
			Map<String, Integer> pieceIndex = new HashMap<>();
			for (int i = 0; i < n; i++) {
				RoadPiece piece = this.pieces[i];
				pieceIndex.put(piece.id(), i);
				this.xs[i] = piece.path().stream().mapToDouble((p) -> x(p.lng())).toArray();
				this.ys[i] = piece.path().stream().mapToDouble((p) -> y(p.lat())).toArray();
				int last = this.xs[i].length - 1;
				for (int k = 1; k <= last; k++) {
					this.length[i] += Math.hypot(this.xs[i][k] - this.xs[i][k - 1], this.ys[i][k] - this.ys[i][k - 1]);
				}
				this.nodeA[i] = node(nodeIndex, piece.nodeA(), this.xs[i][0], this.ys[i][0]);
				this.nodeB[i] = node(nodeIndex, piece.nodeB(), this.xs[i][last], this.ys[i][last]);
				this.piecesByNode.get(this.nodeA[i]).add(i);
				if (this.nodeB[i] != this.nodeA[i]) {
					this.piecesByNode.get(this.nodeB[i]).add(i);
				}
			}
			for (int i = 0; i < n; i++) {
				Integer representative = pieceIndex.get(this.pieces[i].representativeId());
				this.counted[i] = (representative != null) ? representative : i;
				this.reversed[i] = isReversed(i, this.counted[i]);
			}
		}

		private static Collection<RoadPiece> fetch(List<MatchPoint> points, RoadStore roads) {
			Map<String, RoadPiece> found = new TreeMap<>();
			List<MatchPoint> centers = new ArrayList<>();
			for (MatchPoint point : points) {
				boolean near = centers.stream()
					.anyMatch((c) -> TrackEvaluator.haversineMeters(c.lat(), c.lng(), point.lat(), point.lng()) <= FETCH_STEP_M);
				if (!near) {
					centers.add(point);
					roads.findNear(point.lat(), point.lng(), FETCH_RADIUS_M).forEach((p) -> found.put(p.id(), p));
				}
			}
			return found.values();
		}

		private int node(Map<String, Integer> index, String name, double x, double y) {
			return index.computeIfAbsent(name, (ignored) -> {
				this.nodes.add(new double[] { x, y });
				this.piecesByNode.add(new ArrayList<>());
				return this.nodes.size() - 1;
			});
		}

		private boolean isReversed(int piece, int other) {
			int last = this.xs[piece].length - 1;
			int otherLast = this.xs[other].length - 1;
			double dot = (this.xs[piece][last] - this.xs[piece][0]) * (this.xs[other][otherLast] - this.xs[other][0])
					+ (this.ys[piece][last] - this.ys[piece][0]) * (this.ys[other][otherLast] - this.ys[other][0]);
			return dot < 0;
		}

		double x(double lng) {
			return (lng - this.originLng) * this.metersPerLng;
		}

		double y(double lat) {
			return (lat - this.originLat) * M_PER_DEG;
		}

		List<Integer> piecesAt(int node) {
			return this.piecesByNode.get(node);
		}

		double nodeDistance(int a, int b) {
			return Math.hypot(this.nodes.get(a)[0] - this.nodes.get(b)[0], this.nodes.get(a)[1] - this.nodes.get(b)[1]);
		}

		List<Candidate> near(double px, double py, double errorM) {
			List<Candidate> found = new ArrayList<>();
			for (int i = 0; i < this.pieces.length; i++) {
				if (Math.abs(this.xs[i][0] - px) > CANDIDATE_RADIUS_M + this.length[i]
						|| Math.abs(this.ys[i][0] - py) > CANDIDATE_RADIUS_M + this.length[i]) {
					continue;
				}
				double best = Double.POSITIVE_INFINITY;
				double along = 0;
				double walked = 0;
				for (int k = 1; k < this.xs[i].length; k++) {
					double dx = this.xs[i][k] - this.xs[i][k - 1];
					double dy = this.ys[i][k] - this.ys[i][k - 1];
					double squared = dx * dx + dy * dy;
					double part = Math.sqrt(squared);
					double t = (squared == 0) ? 0 : Math.max(0, Math.min(1,
							((px - this.xs[i][k - 1]) * dx + (py - this.ys[i][k - 1]) * dy) / squared));
					double distance = Math.hypot(px - this.xs[i][k - 1] - dx * t, py - this.ys[i][k - 1] - dy * t);
					if (distance < best) {
						best = distance;
						along = walked + t * part;
					}
					walked += part;
				}
				if (best <= CANDIDATE_RADIUS_M) {
					found.add(new Candidate(i, along, HmmRoadMatcher.score(best, errorM)));
				}
			}
			return found;
		}

		/**
		 * 두 자리 사이의 가장 짧은 길. {@code crossed}를 주면 가운데를 지나간 조각을 {@code 자리 * 2 + 방향}으로 담는다.
		 */
		double route(Candidate from, Candidate to, Set<Integer> crossed) {
			int i = from.piece();
			int j = to.piece();
			double lengthI = this.length[i];
			double lengthJ = this.length[j];
			if (i == j) {
				double low = Math.min(from.along(), to.along());
				double high = Math.max(from.along(), to.along());
				if (crossed != null && low < high && low <= lengthI / 2 && lengthI / 2 <= high) {
					cross(crossed, i, to.along() > from.along());
				}
				return high - low;
			}
			double best = Double.POSITIVE_INFINITY;
			boolean leaveByB = false;
			boolean enterByB = false;
			for (boolean byB : new boolean[] { false, true }) {
				double head = byB ? lengthI - from.along() : from.along();
				Reach reach = reach(byB ? this.nodeB[i] : this.nodeA[i]);
				for (boolean intoB : new boolean[] { false, true }) {
					double tail = intoB ? lengthJ - to.along() : to.along();
					double sum = head + reach.distance(intoB ? this.nodeB[j] : this.nodeA[j]) + tail;
					if (sum < best) {
						best = sum;
						leaveByB = byB;
						enterByB = intoB;
					}
				}
			}
			if (crossed != null && !Double.isInfinite(best)) {
				double head = leaveByB ? lengthI - from.along() : from.along();
				double tail = enterByB ? lengthJ - to.along() : to.along();
				if (head > lengthI / 2) {
					cross(crossed, i, leaveByB);
				}
				Reach reach = reach(leaveByB ? this.nodeB[i] : this.nodeA[i]);
				int node = enterByB ? this.nodeB[j] : this.nodeA[j];
				while (node != reach.start) {
					Step step = reach.steps.get(node);
					cross(crossed, step.piece(), this.nodeB[step.piece()] == node);
					node = step.previous();
				}
				if (tail > lengthJ / 2) {
					cross(crossed, j, !enterByB);
				}
			}
			return best;
		}

		private void cross(Set<Integer> crossed, int piece, boolean towardB) {
			crossed.add(this.counted[piece] * 2 + ((towardB != this.reversed[piece]) ? 1 : 0));
		}

		private Reach reach(int node) {
			return this.reaches.computeIfAbsent(node, this::explore);
		}

		/** 갈림길 하나에서 {@link #MAX_ROUTE_M}까지 갈 수 있는 곳 (다익스트라). */
		private Reach explore(int start) {
			Map<Integer, Step> steps = new HashMap<>();
			Set<Integer> done = new HashSet<>();
			steps.put(start, new Step(0, start, -1));
			PriorityQueue<double[]> queue = new PriorityQueue<>(
					(a, b) -> (a[0] != b[0]) ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
			queue.add(new double[] { 0, start });
			while (!queue.isEmpty()) {
				double[] head = queue.poll();
				int node = (int) head[1];
				if (!done.add(node)) {
					continue;
				}
				for (int piece : this.piecesByNode.get(node)) {
					int next = (this.nodeA[piece] == node) ? this.nodeB[piece] : this.nodeA[piece];
					double distance = head[0] + this.length[piece];
					Step known = steps.get(next);
					if (distance <= MAX_ROUTE_M && (known == null || distance < known.distance())) {
						steps.put(next, new Step(distance, node, piece));
						queue.add(new double[] { distance, next });
					}
				}
			}
			return new Reach(start, steps);
		}

	}

	private record Step(double distance, int previous, int piece) {
	}

	private record Reach(int start, Map<Integer, Step> steps) {

		double distance(int node) {
			Step step = this.steps.get(node);
			return (step == null) ? Double.POSITIVE_INFINITY : step.distance();
		}

	}

}
