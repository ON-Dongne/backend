package com.ondongne.alert.application;

/**
 * 착의 추출이 대략 위치({@code REGION}) 수집 경보에 목격 장소를 채웠음을 알린다(003 T061). 그 장소로 좌표를 한 번 다시
 * 찾는 데 쓴다. 메모리 안에서만 오가며 로그에 남기지 않는다(FR-009).
 */
public record LastSeenPlaceFilledEvent(long alertId, String place) {
}
