package com.ondongne.report.api.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 관리자 목격 제보 상태 변경 요청 DTO (UNHANDLED, FORWARDED, HIDDEN).
 */
public record UpdateReportStatusRequest(@NotBlank String status) {
}
