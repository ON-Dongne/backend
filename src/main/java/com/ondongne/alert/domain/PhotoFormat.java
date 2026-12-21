package com.ondongne.alert.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * 받는 사진 형식 (contracts/admin-alerts.md): JPEG, PNG, WebP.
 */
public enum PhotoFormat {

	JPEG("jpg"), PNG("png"), WEBP("webp");

	private static final byte[] JPEG_HEAD = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF };

	private static final byte[] PNG_HEAD = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' };

	private final String extension;

	PhotoFormat(String extension) {
		this.extension = extension;
	}

	public String extension() {
		return this.extension;
	}

	/**
	 * 내용의 첫 바이트로 형식을 알아낸다. 세 형식이 아니면 비어 있다.
	 */
	public static Optional<PhotoFormat> detect(byte[] content) {
		if (matches(content, 0, JPEG_HEAD)) {
			return Optional.of(JPEG);
		}
		if (matches(content, 0, PNG_HEAD)) {
			return Optional.of(PNG);
		}
		if (matches(content, 0, ascii("RIFF")) && matches(content, 8, ascii("WEBP"))) {
			return Optional.of(WEBP);
		}
		return Optional.empty();
	}

	private static boolean matches(byte[] content, int from, byte[] expected) {
		return content.length >= from + expected.length
				&& Arrays.equals(content, from, from + expected.length, expected, 0, expected.length);
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

}
