package com.ondongne.alert.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 공식 해제 응답 (005 contracts/admin-release.md 1장). {@code releases}의 첫 원소가 요청한 경보다.
 * @param alreadyReleased 요청 전에 이미 해제돼 있었으면 {@code true}. 이때 새로 지우거나 기록하지 않았다
 * @param releaseGroupId 함께 해제된 묶음 번호. 해제 기록 없이 해제된 경보(001 시드)면 {@code null}
 * @param releasedAt 요청한 경보의 해제 시각
 */
public record ReleaseGroupResponse(boolean alreadyReleased, Long releaseGroupId, OffsetDateTime releasedAt,
		List<ReleaseItemResponse> releases) {
}
