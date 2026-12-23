package com.ondongne.search.api.dto;

import java.util.List;

/**
 * 공개된 발길이 하나라도 있는 진행 중 경보 번호 (004 contracts/density.md 1-1절). 위치와 인원은 담지 않는다.
 */
public record FootprintAlertsResponse(List<Long> alertIds) {
}
