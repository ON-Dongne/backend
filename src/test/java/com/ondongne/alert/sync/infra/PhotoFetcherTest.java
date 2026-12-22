package com.ondongne.alert.sync.infra;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;

import com.ondongne.alert.infra.LocalPhotoStorage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 안전Dream 사진 저장 거르기 (T021, research 2-1). 디코드한 크기가 5MB 이하이고 JPEG·PNG 시작 표식이 맞을 때만 저장하고, 비었거나
 * 깨졌거나 제한을 넘거나 다른 형식이면 저장하지 않는다. 저장이 실패해도 수집을 멈추지 않고, 로그에는 예외 종류만 남긴다. 사진은
 * 모두 시작 표식만 맞춘 가짜 바이트다.
 */
@DisplayName("T021 안전Dream 사진 거르기")
@ExtendWith(OutputCaptureExtension.class)
class PhotoFetcherTest {

	private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3 };

	private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 4, 5, 6 };

	private static final byte[] GIF = "GIF89a-fake".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] WEBP = "RIFF0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);

	@TempDir
	Path uploadDir;

	private PhotoFetcher fetcher() {
		return new PhotoFetcher(new LocalPhotoStorage(this.uploadDir.toString()));
	}

	private static String base64(byte[] content) {
		return Base64.getEncoder().encodeToString(content);
	}

	@Test
	@DisplayName("JPEG는 jpg로, 줄바꿈이 섞인 PNG는 png로 저장하고 바이트가 그대로다")
	void storesJpegAndPng() throws IOException {
		PhotoFetcher fetcher = fetcher();

		assertThat(fetcher.store(1L, base64(JPEG))).contains("alerts/1/photo.jpg");
		String wrapped = Base64.getMimeEncoder(4, "\r\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(PNG);
		assertThat(fetcher.store(2L, "  " + wrapped + "\n")).contains("alerts/2/photo.png");

		assertThat(Files.readAllBytes(this.uploadDir.resolve("alerts/1/photo.jpg"))).isEqualTo(JPEG);
		assertThat(Files.readAllBytes(this.uploadDir.resolve("alerts/2/photo.png"))).isEqualTo(PNG);
	}

	@Test
	@DisplayName("값이 없거나 비었거나 디코드 결과가 0바이트면 저장하지 않는다")
	void skipsMissingOrEmpty() {
		PhotoFetcher fetcher = fetcher();

		assertThat(fetcher.store(1L, null)).isEmpty();
		assertThat(fetcher.store(1L, "")).isEmpty();
		assertThat(fetcher.store(1L, "   \n")).isEmpty();
		// MIME 디코더는 base64 밖 글자를 건너뛰므로 남는 바이트가 없다
		assertThat(fetcher.store(1L, "!!!!")).isEmpty();
		assertThat(this.uploadDir.resolve("alerts")).doesNotExist();
	}

	@Test
	@DisplayName("JPEG·PNG가 아니면(GIF, WebP, 아무 바이트) 저장하지 않는다")
	void skipsOtherFormats() {
		PhotoFetcher fetcher = fetcher();

		assertThat(fetcher.store(1L, base64(GIF))).isEmpty();
		assertThat(fetcher.store(1L, base64(WEBP))).isEmpty();
		assertThat(fetcher.store(1L, base64(new byte[] { 1, 2, 3, 4 }))).isEmpty();
		assertThat(this.uploadDir.resolve("alerts")).doesNotExist();
	}

	@Test
	@DisplayName("디코드한 크기가 5MB를 넘거나 base64 글자 수가 상한을 넘으면 저장하지 않는다")
	void skipsOversized() {
		PhotoFetcher fetcher = fetcher();
		byte[] justOver = Arrays.copyOf(JPEG, PhotoFetcher.MAX_BYTES + 1);
		byte[] atLimit = Arrays.copyOf(JPEG, PhotoFetcher.MAX_BYTES);

		assertThat(fetcher.store(1L, base64(justOver))).isEmpty();
		assertThat(fetcher.store(2L, "A".repeat(PhotoFetcher.MAX_BYTES * 2))).isEmpty();
		assertThat(this.uploadDir.resolve("alerts")).doesNotExist();
		// 경계값 5MB는 저장한다
		assertThat(fetcher.store(3L, base64(atLimit))).contains("alerts/3/photo.jpg");
	}

	@Test
	@DisplayName("깨진 base64와 저장 실패는 빈 결과이고, 로그에는 예외 종류만 남고 데이터·경로는 없다")
	void malformedAndStorageFailureAreLoggedWithoutData(CapturedOutput output) throws IOException {
		String broken = "/9j/AAA=extra=";
		assertThat(fetcher().store(1L, broken)).isEmpty();

		// 업로드 폴더 자리에 파일이 있으면 하위 폴더를 만들 수 없다
		Path notADir = Files.createFile(this.uploadDir.resolve("not-a-dir"));
		PhotoFetcher failing = new PhotoFetcher(new LocalPhotoStorage(notADir.toString()));
		String jpeg = base64(JPEG);
		assertThat(failing.store(7L, jpeg)).isEmpty();

		assertThat(output.getOut()).contains("collected photo skipped alertId=1 type=IllegalArgumentException")
			.contains("collected photo skipped alertId=7 type=UncheckedIOException")
			.doesNotContain(broken)
			.doesNotContain(jpeg)
			.doesNotContain(notADir.toString());
	}

}
