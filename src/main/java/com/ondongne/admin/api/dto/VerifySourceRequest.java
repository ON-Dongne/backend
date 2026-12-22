package com.ondongne.admin.api.dto;

/**
 * 변환 확인 요청 (contracts/admin-sync.md 3절). 값 검사는 컨트롤러가 정해진 오류 코드로 한다.
 * @param alertId 관리자가 원문과 변환을 대조한 대기 경보 번호
 * @param result {@code CORRECT} 또는 {@code WRONG}
 */
public record VerifySourceRequest(Long alertId, String result) {

}
