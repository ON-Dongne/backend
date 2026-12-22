package com.ondongne.alert.sync;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SyncCall;
import com.ondongne.alert.domain.SyncCounts;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.infra.SyncCallRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

/**
 * 출처 호출 한 번을 {@code sync_calls}에 남기고 출처 상태를 고친다 (data-model.md, contracts/public-sources.md 4절). 실명·좌표·
 * 원문·원본 응답·키는 기록하지 않고 결과와 건수만 남긴다(FR-009).
 */
@Component
public class SyncCallRecorder {

	private static final Logger log = LoggerFactory.getLogger(SyncCallRecorder.class);

	private final SyncCallRepository repository;

	private final SourceStateService sourceStateService;

	private final Clock clock;

	public SyncCallRecorder(SyncCallRepository repository, SourceStateService sourceStateService, Clock clock) {
		this.repository = repository;
		this.sourceStateService = sourceStateService;
		this.clock = clock;
	}

	public OffsetDateTime now() {
		return OffsetDateTime.now(this.clock);
	}

	/** 정상 호출. 받은 건수가 0이면 {@code OK_EMPTY}, 아니면 {@code OK}다. */
	@Transactional
	public SyncCall success(AlertSource source, OffsetDateTime startedAt, String sourceCode, SyncCounts counts) {
		SyncResult result = (counts.received() > 0) ? SyncResult.OK : SyncResult.OK_EMPTY;
		return record(source, startedAt, result, sourceCode, counts);
	}

	/** 키가 없어 호출하지 않았다. 연속 실패는 바꾸지 않는다. */
	@Transactional
	public SyncCall skippedNoKey(AlertSource source) {
		OffsetDateTime now = now();
		return record(source, now, SyncResult.SKIPPED_NO_KEY, null, SyncCounts.NONE);
	}

	/** 호출이 예외로 끝났다. 결과는 {@link #classify(Exception)}로 나눈다. */
	@Transactional
	public SyncCall failure(AlertSource source, OffsetDateTime startedAt, Exception error) {
		SyncResult result = classify(error);
		String code = (error instanceof RestClientResponseException http) ? String.valueOf(http.getStatusCode().value())
				: null;
		return record(source, startedAt, result, code, SyncCounts.NONE);
	}

	/**
	 * 출처가 오류 결과 코드를 준 경우. 하루 호출 한도 초과 코드(긴급재난문자 게이트웨이 {@code 22}, 안전Dream {@code 80})는
	 * {@code RATE_LIMITED}, 그 밖에는 {@code HTTP_ERROR}다(contracts/public-sources.md 4절, T064).
	 */
	@Transactional
	public SyncCall sourceError(AlertSource source, OffsetDateTime startedAt, String sourceCode) {
		SyncResult result = isRateLimitCode(source, sourceCode) ? SyncResult.RATE_LIMITED : SyncResult.HTTP_ERROR;
		return record(source, startedAt, result, sourceCode, SyncCounts.NONE);
	}

	static boolean isRateLimitCode(AlertSource source, String sourceCode) {
		return switch (source) {
			case DISASTER_SMS -> "22".equals(sourceCode);
			case SAFE182 -> "80".equals(sourceCode);
			default -> false;
		};
	}

	@Transactional
	public SyncCall record(AlertSource source, OffsetDateTime startedAt, SyncResult result, String sourceCode,
			SyncCounts counts) {
		OffsetDateTime finishedAt = now();
		String code = truncate(sourceCode);
		SyncCall call = this.repository
			.save(SyncCall.finished(source, startedAt, finishedAt, result, code, counts));
		this.sourceStateService.recordCall(source, result, code, finishedAt);
		log.info("sync call source={} result={} code={} received={} matched={} created={} updated={}", source, result,
				code, counts.received(), counts.matched(), counts.created(), counts.updated());
		return call;
	}

	/**
	 * 예외를 결과로 나눈다 (contracts/public-sources.md 4절). HTTP 상태 오류는 {@code HTTP_ERROR}(429는 {@code RATE_LIMITED}), 시간 초과는
	 * {@code TIMEOUT}, 응답 해석 실패는 {@code PARSE_ERROR}. 연결 실패 같은 그 밖의 입출력 오류는 {@code HTTP_ERROR}로 본다.
	 */
	public static SyncResult classify(Exception error) {
		if (error instanceof RestClientResponseException http) {
			return (http.getStatusCode().value() == 429) ? SyncResult.RATE_LIMITED : SyncResult.HTTP_ERROR;
		}
		if (hasCause(error, SocketTimeoutException.class) || hasCause(error, HttpTimeoutException.class)) {
			return SyncResult.TIMEOUT;
		}
		if (hasCause(error, JacksonException.class) || error instanceof IllegalArgumentException) {
			return SyncResult.PARSE_ERROR;
		}
		if (error instanceof ResourceAccessException) {
			return SyncResult.HTTP_ERROR;
		}
		return SyncResult.PARSE_ERROR;
	}

	private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
		for (Throwable t = error; t != null; t = t.getCause()) {
			if (type.isInstance(t)) {
				return true;
			}
		}
		return false;
	}

	private static String truncate(String code) {
		if (code == null) {
			return null;
		}
		return (code.length() <= 20) ? code : code.substring(0, 20);
	}

}
