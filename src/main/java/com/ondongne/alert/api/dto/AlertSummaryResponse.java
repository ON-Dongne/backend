package com.ondongne.alert.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.common.config.TimeConfig;

/**
 * 홈 목록 항목 (contracts/alerts.md {@code GET /api/alerts} 응답, 003 contracts/alerts-delta.md 1절). 진행 중 공개 경보만
 * 담는다.
 *
 * @param source {@code TEST}, {@code DISASTER_SMS}, {@code SAFE182}
 * @param isTest data-model.md {@code alerts.source}가 {@code TEST}이면 {@code true}. 화면은 TEST 배지를 붙인다
 * @param sources 사건에 묶인 출처 목록. 단독 경보는 {@code [source]}
 * @param coordPrecision {@code EXACT}, {@code REGION}, {@code NONE}. {@code NONE}이면 좌표·장소가 {@code null}이다
 * @param distanceKm 소수 첫째 자리. 위치 없이 부르면 {@code null}
 * @param appearanceTags 미상이 아닌 상의·하의·신발·특징 최대 4개. 추출 중·실패면 빈 배열
 * @param extractStatus {@code PENDING}, {@code SUCCESS}, {@code FAILED}
 */
public record AlertSummaryResponse(long alertId, String source, @JsonProperty("isTest") boolean isTest,
		List<String> sources, String coordPrecision, String status, String regionName, String lastSeenAddr,
		Double lastSeenLat, Double lastSeenLng, OffsetDateTime issuedAt, Double distanceKm,
		MissingPersonSummary missingPerson, List<String> appearanceTags, String extractStatus) {

	static final int MAX_TAGS = 4;

	/** 단독 경보. {@code sources}는 {@code [source]}다. */
	public static AlertSummaryResponse of(Alert alert, Double distanceKm) {
		return of(alert, distanceKm, List.of(alert.getSource()));
	}

	/**
	 * @param sources 사건에 묶인 출처. 비어 있으면 {@code [source]}로 본다
	 */
	public static AlertSummaryResponse of(Alert alert, Double distanceKm, List<AlertSource> sources) {
		MissingPerson person = alert.getMissingPerson();
		Appearance appearance = (person != null) ? person.getAppearance() : null;
		return new AlertSummaryResponse(alert.getId(), alert.getSource().name(),
				alert.getSource() == AlertSource.TEST, sourceNames(alert, sources), alert.getCoordPrecision().name(),
				alert.getStatus().name(), alert.getRegionName(), alert.getLastSeenAddr(),
				toDouble(alert.getLastSeenLat()), toDouble(alert.getLastSeenLng()),
				TimeConfig.toKst(alert.getIssuedAt()), distanceKm, MissingPersonSummary.of(alert.getId(), person),
				appearanceTags(appearance), (appearance != null) ? appearance.getExtractStatus().name() : null);
	}

	static List<String> sourceNames(Alert alert, List<AlertSource> sources) {
		List<AlertSource> effective = (sources == null || sources.isEmpty()) ? List.of(alert.getSource()) : sources;
		return effective.stream().map(AlertSource::name).toList();
	}

	public static Double toDouble(BigDecimal value) {
		return (value != null) ? value.doubleValue() : null;
	}

	/**
	 * 카드용 착의 태그. 상의·하의·신발 순서이고, 특징은 쉼표로 나눠 낱말마다 태그 하나로 만든다. 추출이 끝나지 않았거나
	 * 실패했으면 빈 배열이다.
	 */
	static List<String> appearanceTags(Appearance appearance) {
		if (appearance == null || appearance.getExtractStatus() != ExtractStatus.SUCCESS) {
			return List.of();
		}
		List<String> tags = new ArrayList<>();
		addIfPresent(tags, appearance.getTop());
		addIfPresent(tags, appearance.getBottom());
		addIfPresent(tags, appearance.getShoes());
		if (appearance.getFeatures() != null) {
			Arrays.stream(appearance.getFeatures().split(",")).forEach((feature) -> addIfPresent(tags, feature));
		}
		return List.copyOf(tags.subList(0, Math.min(tags.size(), MAX_TAGS)));
	}

	private static void addIfPresent(List<String> tags, String value) {
		if (value != null && !value.isBlank()) {
			tags.add(value.strip());
		}
	}

	/**
	 * 목록 카드의 실종자 정보. 선택 항목을 넣지 않았으면 그 필드가 {@code null}이다.
	 *
	 * @param photoUrl 사진이 있을 때만 {@code /api/alerts/{id}/photo}. 저장 경로는 내보내지 않는다
	 */
	public record MissingPersonSummary(String nameMasked, String gender, Integer age, String photoUrl) {

		static MissingPersonSummary of(long alertId, MissingPerson person) {
			if (person == null) {
				return null;
			}
			String photoUrl = (person.getPhotoPath() != null) ? AlertSummaryResponse.photoUrl(alertId) : null;
			return new MissingPersonSummary(person.getNameMasked(),
					(person.getGender() != null) ? person.getGender().name() : null, person.getAge(), photoUrl);
		}

	}

	public static String photoUrl(long alertId) {
		return "/api/alerts/" + alertId + "/photo";
	}

}
