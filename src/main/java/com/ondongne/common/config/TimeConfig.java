package com.ondongne.common.config;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.TimeZone;

import tools.jackson.databind.cfg.DateTimeFeature;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 서버 시각 기준. 서비스는 {@link Clock}으로 현재 시각을 얻고(테스트에서 고정 가능), JSON은 시각을
 * {@code 2026-12-21T14:05:00+09:00} 형식의 ISO 8601로 내보낸다 (contracts/common.md).
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

	public static final ZoneId KST = ZoneId.of("Asia/Seoul");

	@Bean
	public Clock clock() {
		return Clock.system(KST);
	}

	@Bean
	public JsonMapperBuilderCustomizer kstDateTimeCustomizer() {
		return (builder) -> builder.defaultTimeZone(TimeZone.getTimeZone(KST))
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.enable(DateTimeFeature.WRITE_DATES_WITH_CONTEXT_TIME_ZONE);
	}

	/**
	 * DB에서 읽은 시각을 응답용 {@code +09:00} 시각으로 맞춘다.
	 */
	public static OffsetDateTime toKst(OffsetDateTime time) {
		return (time != null) ? time.atZoneSameInstant(KST).toOffsetDateTime() : null;
	}

}
