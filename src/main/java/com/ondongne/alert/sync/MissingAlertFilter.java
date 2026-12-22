package com.ondongne.alert.sync;

import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * 긴급재난문자 가운데 실종경보 문자만 고른다 (research 1-4, FR-003). 재난 종류 값({@code DST_SE_NM})은 실종 문자도 모두
 * {@code 기타}라 쓰지 않고 본문만 본다.
 * <ul>
 * <li>"실종"과 함께 "찾습니다"·"배회"·"목격"·"연락" 중 하나가 있다</li>
 * <li>또는 "찾습니다"와 나이 표기(예: 79세)가 함께 있다</li>
 * </ul>
 */
@Component
public class MissingAlertFilter {

	private static final List<String> COMPANIONS = List.of("찾습니다", "배회", "목격", "연락");

	private static final Pattern AGE = Pattern.compile("\\d{1,3}\\s*세");

	public boolean isMissingAlert(String text) {
		if (text == null || text.isBlank()) {
			return false;
		}
		if (text.contains("실종") && COMPANIONS.stream().anyMatch(text::contains)) {
			return true;
		}
		return text.contains("찾습니다") && AGE.matcher(text).find();
	}

}
