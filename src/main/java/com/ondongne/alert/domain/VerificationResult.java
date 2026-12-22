package com.ondongne.alert.domain;

/**
 * 관리자가 첫 실데이터 변환을 보고 내린 판단 (contracts/admin-sync.md 3절, research 4절).
 */
public enum VerificationResult {

	/** 변환 맞음. 출처를 검증됨으로 바꾸고 대기 경보를 공개한다. */
	CORRECT,

	/** 변환 틀림. 출처를 미검증({@code MAPPING_WRONG})으로 두고 경보는 그대로 둔다. */
	WRONG

}
