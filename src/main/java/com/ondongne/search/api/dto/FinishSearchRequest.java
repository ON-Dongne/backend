package com.ondongne.search.api.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/**
 * 원자적 수색 종료 요청 {@code PATCH /api/searches/{sessionId}/finish}.
 * {@code points}는 생략하거나 {@code null}로 보낼 수 있으며, 이 경우 빈 목록으로 처리한다.
 */
public record FinishSearchRequest(@Size(max = 100) List<@Valid TrackPointInput> points) {

	public List<TrackPointInput> pointsOrEmpty() {
		return (this.points == null) ? List.of() : this.points;
	}

}
