package com.ondongne.admin.api.dto;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.api.dto.AlertDetailResponse.AppearanceDetail;
import com.ondongne.alert.api.dto.AlertDetailResponse.MissingPersonDetail;
import com.ondongne.alert.api.dto.AlertSummaryResponse;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertVisibility;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.common.config.TimeConfig;

/**
 * 관제용 경보 한 건 (contracts/admin-sync.md 2절). 실명은 가린 값만 준다. 원문({@code rawMessage})과 착의 전체
 * ({@code appearance})는 변환 확인을 위해 {@code PENDING_REVIEW} 경보에만 준다.
 *
 * @param statusLabel 관제 화면 표시 문구. 검증 대기, "목록에서 사라짐 · 확인 필요", "기한 만료 · 확인 필요"(FR-018b). 공개면
 * {@code null}
 * @param extractStatus 착의 추출 상태. 실종자 행이 없으면 {@code null}
 */
public record AdminAlertResponse(long alertId, String source, @JsonProperty("isTest") boolean isTest,
		String visibility, String statusLabel, Long incidentId, String coordPrecision, String regionName,
		String lastSeenAddr, Double lastSeenLat, Double lastSeenLng, OffsetDateTime issuedAt,
		MissingPersonDetail missingPerson, int missCount, OffsetDateTime lastSeenInSourceAt, OffsetDateTime expiresAt,
		String extractStatus, @JsonInclude(JsonInclude.Include.NON_NULL) String rawMessage,
		@JsonInclude(JsonInclude.Include.NON_NULL) AppearanceDetail appearance) {

	public static AdminAlertResponse of(Alert alert) {
		MissingPerson person = alert.getMissingPerson();
		boolean pending = alert.getVisibility() == AlertVisibility.PENDING_REVIEW;
		String extractStatus = (person != null && person.getAppearance() != null)
				? person.getAppearance().getExtractStatus().name() : null;
		return new AdminAlertResponse(alert.getId(), alert.getSource().name(), alert.getSource() == AlertSource.TEST,
				alert.getVisibility().name(), statusLabel(alert.getVisibility()), alert.getIncidentId(),
				alert.getCoordPrecision().name(), alert.getRegionName(), alert.getLastSeenAddr(),
				AlertSummaryResponse.toDouble(alert.getLastSeenLat()),
				AlertSummaryResponse.toDouble(alert.getLastSeenLng()), TimeConfig.toKst(alert.getIssuedAt()),
				MissingPersonDetail.of(alert.getId(), person), alert.getMissCount(),
				TimeConfig.toKst(alert.getLastSeenInSourceAt()), TimeConfig.toKst(alert.getExpiresAt()), extractStatus,
				pending ? alert.getRawMessage() : null,
				(pending && person != null) ? AppearanceDetail.of(person.getAppearance()) : null);
	}

	/** 관제 화면 상태 문구 (FR-018b). */
	static String statusLabel(AlertVisibility visibility) {
		return switch (visibility) {
			case PUBLIC -> null;
			case PENDING_REVIEW -> "검증 대기";
			case HIDDEN_MISSING -> "목록에서 사라짐 · 확인 필요";
			case HIDDEN_EXPIRED -> "기한 만료 · 확인 필요";
		};
	}

}
