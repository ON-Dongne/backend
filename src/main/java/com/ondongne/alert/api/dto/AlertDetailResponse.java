package com.ondongne.alert.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.common.config.TimeConfig;

/**
 * 경보 상세 (contracts/alerts.md {@code GET /api/alerts/{alertId}} 응답, 003 contracts/alerts-delta.md 2절). 진행 중이고
 * 검증 전이 아닌 경보만 담는다.
 *
 * @param isTest data-model.md {@code alerts.source}가 {@code TEST}이면 {@code true}. 화면은 TEST 배지를 붙인다
 * @param sourceLabel 출처 표시 문구 (FR-015). 두 출처가 연결되면 {@code 안전Dream · 긴급재난문자}
 * @param sources 사건에 묶인 출처 목록. 단독 경보는 {@code [source]}
 * @param coordPrecision {@code EXACT}, {@code REGION}, {@code NONE}. {@code NONE}이면 좌표·장소가 {@code null}이다
 * @param joinable 새 수색 참여를 받으면 {@code true}({@code visibility == PUBLIC}). 화면은 {@code false}일 때 참여 버튼을 끈다
 * @param rawMessage 경보 원문 전문
 * @param missingPerson 실종자 행이 없으면 {@code null}
 * @param appearance 착의 행이 없으면 {@code null}
 */
public record AlertDetailResponse(long alertId, String source, @JsonProperty("isTest") boolean isTest,
		String sourceLabel, List<String> sources, String coordPrecision, boolean joinable, String status,
		String regionName, String lastSeenAddr, Double lastSeenLat, Double lastSeenLng, String rawMessage,
		OffsetDateTime issuedAt, MissingPersonDetail missingPerson, AppearanceDetail appearance) {

	/** 단독 경보. {@code sources}는 {@code [source]}다. */
	public static AlertDetailResponse of(Alert alert) {
		return of(alert, List.of(alert.getSource()));
	}

	/**
	 * @param sources 사건에 묶인 출처. 비어 있으면 {@code [source]}로 본다
	 */
	public static AlertDetailResponse of(Alert alert, List<AlertSource> sources) {
		return of(alert, sources, alert.isJoinable());
	}

	/**
	 * @param joinable 새 수색 참여를 받는지. 사건에 묶인 경보는 대표 경보의 공개 상태까지 본 값이다(003 FR-018)
	 */
	public static AlertDetailResponse of(Alert alert, List<AlertSource> sources, boolean joinable) {
		MissingPerson person = alert.getMissingPerson();
		List<String> names = AlertSummaryResponse.sourceNames(alert, sources);
		return new AlertDetailResponse(alert.getId(), alert.getSource().name(),
				alert.getSource() == AlertSource.TEST, sourceLabel(alert.getSource(), names), names,
				alert.getCoordPrecision().name(), joinable, alert.getStatus().name(), alert.getRegionName(),
				alert.getLastSeenAddr(), AlertSummaryResponse.toDouble(alert.getLastSeenLat()),
				AlertSummaryResponse.toDouble(alert.getLastSeenLng()), alert.getRawMessage(),
				TimeConfig.toKst(alert.getIssuedAt()), MissingPersonDetail.of(alert.getId(), person),
				AppearanceDetail.of((person != null) ? person.getAppearance() : null));
	}

	/** 두 공공 출처가 한 사건으로 묶이면 함께 적는다. 그 밖에는 경보 자신의 출처 이름이다. */
	static String sourceLabel(AlertSource source, List<String> sources) {
		if (sources.contains(AlertSource.SAFE182.name()) && sources.contains(AlertSource.DISASTER_SMS.name())) {
			return sourceLabel(AlertSource.SAFE182) + " · " + sourceLabel(AlertSource.DISASTER_SMS);
		}
		return sourceLabel(source);
	}

	/** 출처 표시 문구 (FR-015, contracts/alerts-delta.md 2절). */
	static String sourceLabel(AlertSource source) {
		return switch (source) {
			case TEST -> "TEST · 모의 발령";
			case DISASTER_SMS -> "긴급재난문자";
			case SAFE182 -> "안전Dream";
		};
	}

	/**
	 * 실종자 정보. 가린 이름·성별·나이·실종 일시는 없으면 {@code null}이고 화면은 "미상"으로 보여 준다.
	 *
	 * @param photoUrl 사진이 있을 때만 {@code /api/alerts/{id}/photo}. 저장 경로는 내보내지 않는다
	 */
	public record MissingPersonDetail(String nameMasked, String gender, Integer age, OffsetDateTime missingAt,
			String photoUrl) {

		public static MissingPersonDetail of(long alertId, MissingPerson person) {
			if (person == null) {
				return null;
			}
			return new MissingPersonDetail(person.getNameMasked(),
					(person.getGender() != null) ? person.getGender().name() : null, person.getAge(),
					TimeConfig.toKst(person.getMissingAt()),
					(person.getPhotoPath() != null) ? AlertSummaryResponse.photoUrl(alertId) : null);
		}

	}

	/**
	 * 착의. {@code extractStatus}가 {@code SUCCESS}일 때만 항목을 채우고, 미상인 항목은 {@code null}이다.
	 */
	public record AppearanceDetail(String extractStatus, Integer heightCm, BodyType bodyType, Garment top,
			Garment bottom, Garment shoes, String features) {

		public static AppearanceDetail of(Appearance appearance) {
			if (appearance == null) {
				return null;
			}
			String status = appearance.getExtractStatus().name();
			if (appearance.getExtractStatus() != ExtractStatus.SUCCESS) {
				return new AppearanceDetail(status, null, null, null, null, null, null);
			}
			return new AppearanceDetail(status, appearance.getHeightCm(), BodyType.of(appearance),
					Garment.of(appearance.getTop(), appearance.getTopColorKey()),
					Garment.of(appearance.getBottom(), appearance.getBottomColorKey()),
					Garment.of(appearance.getShoes(), appearance.getShoesColorKey()), appearance.getFeatures());
		}

	}

	/**
	 * 체형. {@code text}는 원문 표현이고, 세 단계에 맞지 않는 표현이면 {@code level}만 {@code null}이다(clarify Q5).
	 */
	public record BodyType(String text, String level) {

		static BodyType of(Appearance appearance) {
			if (appearance.getBodyTypeText() == null) {
				return null;
			}
			return new BodyType(appearance.getBodyTypeText(),
					(appearance.getBodyTypeLevel() != null) ? appearance.getBodyTypeLevel().name() : null);
		}

	}

	/**
	 * 의류. 원문에 색 낱말이 없으면 {@code colorKey}만 {@code null}이다.
	 */
	public record Garment(String text, String colorKey) {

		static Garment of(String text, String colorKey) {
			return (text != null) ? new Garment(text, colorKey) : null;
		}

	}

}
