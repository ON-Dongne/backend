package com.ondongne.alert.support;

import java.util.Optional;
import java.util.function.Function;

import com.ondongne.alert.domain.AppearanceExtractor;
import com.ondongne.alert.domain.ExtractedAppearance;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 테스트용 가짜 추출기. 실제 언어 모델을 부르지 않고 정해 둔 값을 준다.
 */
@Primary
@Component
public class FakeAppearanceExtractor implements AppearanceExtractor {

	public static final ExtractedAppearance FIXED = new ExtractedAppearance(170, "마른", "빨간 후드티", null, "검정 운동화",
			null);

	private volatile Function<String, Optional<ExtractedAppearance>> behavior = (raw) -> Optional.of(FIXED);

	public void reset() {
		this.behavior = (raw) -> Optional.of(FIXED);
	}

	public void behave(Function<String, Optional<ExtractedAppearance>> behavior) {
		this.behavior = behavior;
	}

	@Override
	public Optional<ExtractedAppearance> extract(String rawMessage) {
		return this.behavior.apply(rawMessage);
	}

	@Override
	public String model() {
		return "fake-model";
	}

}
