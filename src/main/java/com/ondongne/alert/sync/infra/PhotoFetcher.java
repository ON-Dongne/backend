package com.ondongne.alert.sync.infra;

import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.Optional;

import com.ondongne.alert.domain.PhotoFormat;
import com.ondongne.alert.infra.LocalPhotoStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * 안전Dream 응답의 사진({@code tknphotoFile}, 본문 안 base64)을 디코드해 001 {@link LocalPhotoStorage}에 저장한다 (research
 * 2-1). 디코드한 바이트가 5MB 이하이고 JPEG·PNG 시작 표식이 맞을 때만 저장한다. 비었거나 깨졌거나 제한을 넘으면 저장하지 않고,
 * 다음 수집에서 다시 확인한다. 이미지 데이터와 경로는 로그에 남기지 않는다.
 */
@Component
public class PhotoFetcher {

	private static final Logger log = LoggerFactory.getLogger(PhotoFetcher.class);

	/** 디코드한 사진의 최대 크기. */
	static final int MAX_BYTES = 5 * 1024 * 1024;

	/** base64 글자 수 상한. 디코드 전에 큰 값을 걸러 메모리를 아낀다(줄바꿈 여유 포함). */
	private static final int MAX_BASE64_CHARS = (MAX_BYTES / 3 + 1) * 4 + 4096;

	private final LocalPhotoStorage storage;

	public PhotoFetcher(LocalPhotoStorage storage) {
		this.storage = storage;
	}

	/** @return 저장한 사진의 상대 경로. 저장하지 않았으면 비어 있다 */
	public Optional<String> store(long alertId, String base64) {
		if (base64 == null || base64.isBlank() || base64.length() > MAX_BASE64_CHARS) {
			return Optional.empty();
		}
		try {
			byte[] content = Base64.getMimeDecoder().decode(base64.strip());
			if (content.length == 0 || content.length > MAX_BYTES) {
				return Optional.empty();
			}
			Optional<PhotoFormat> format = PhotoFormat.detect(content)
				.filter((f) -> f == PhotoFormat.JPEG || f == PhotoFormat.PNG);
			if (format.isEmpty()) {
				return Optional.empty();
			}
			return Optional.of(this.storage.store(alertId, content, format.get().extension()));
		}
		catch (IllegalArgumentException | UncheckedIOException ex) {
			log.warn("collected photo skipped alertId={} type={}", alertId, ex.getClass().getSimpleName());
			return Optional.empty();
		}
	}

}
