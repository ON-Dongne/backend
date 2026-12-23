package com.ondongne.search.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code ondongne.roads.*}, {@code ondongne.footprint.*} 설정 (008 contracts/road-matching.md 6장).
 * 실제 걷기 시험 뒤 바꿀 값만 둔다.
 */
@Component
@ConfigurationProperties(prefix = "ondongne")
public class RoadProperties {

	private final Roads roads = new Roads();

	private final Footprint footprint = new Footprint();

	public Roads getRoads() {
		return this.roads;
	}

	public Footprint getFootprint() {
		return this.footprint;
	}

	public static class Roads {

		/** 길 자료 디렉터리. 비어 있으면 역삼동 표본을 쓴다. */
		private String dir = "";

		/** 마지막 목격 지점에서 점선을 그리는 반경. */
		private double dotRadiusM = 500;

		public String getDir() {
			return this.dir;
		}

		public void setDir(String dir) {
			this.dir = dir;
		}

		public double getDotRadiusM() {
			return this.dotRadiusM;
		}

		public void setDotRadiusM(double dotRadiusM) {
			this.dotRadiusM = dotRadiusM;
		}

	}

	public static class Footprint {

		/** 공개할 때 가리는 시작점과 끝점 둘레의 직선 거리. */
		private double endpointGuardM = 50;

		/** 길에 맞출 때 쓰는 위치의 정확도 값 상한. */
		private double maxAccuracyM = 15;

		/** 이만큼 움직였을 때만 다음 위치로 쓴다. */
		private double minStepM = 8;

		/** 지나간 길로 칠하는 확률 기준. */
		private double confidence = 0.99;

		/** 이보다 짧은 곁가지는 양쪽 끝이 다른 간 길에 이어질 때만 칠한다. */
		private double minBranchM = 40;

		/** 서버가 뜬 뒤 진행 중 경보의 옛 기록을 다시 계산할지. */
		private boolean rebuildOnStart = true;

		public double getEndpointGuardM() {
			return this.endpointGuardM;
		}

		public void setEndpointGuardM(double endpointGuardM) {
			this.endpointGuardM = endpointGuardM;
		}

		public double getMaxAccuracyM() {
			return this.maxAccuracyM;
		}

		public void setMaxAccuracyM(double maxAccuracyM) {
			this.maxAccuracyM = maxAccuracyM;
		}

		public double getMinStepM() {
			return this.minStepM;
		}

		public void setMinStepM(double minStepM) {
			this.minStepM = minStepM;
		}

		public double getConfidence() {
			return this.confidence;
		}

		public void setConfidence(double confidence) {
			this.confidence = confidence;
		}

		public double getMinBranchM() {
			return this.minBranchM;
		}

		public void setMinBranchM(double minBranchM) {
			this.minBranchM = minBranchM;
		}

		public boolean isRebuildOnStart() {
			return this.rebuildOnStart;
		}

		public void setRebuildOnStart(boolean rebuildOnStart) {
			this.rebuildOnStart = rebuildOnStart;
		}

	}

}
