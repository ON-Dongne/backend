package com.ondongne.search.api.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * 위치 묶음 저장 요청 {@code POST /api/searches/{sessionId}/tracks}.
 */
public record TrackBatchRequest(@NotEmpty @Size(min = 1, max = 100) List<@Valid TrackPointInput> points) {

}
