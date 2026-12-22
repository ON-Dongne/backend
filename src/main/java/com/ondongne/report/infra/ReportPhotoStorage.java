package com.ondongne.report.infra;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * 목격 제보 사진을 {@code ${ondongne.upload-dir}/reports/{alertId}/{uuid}.{ext}}에 저장하고 관리한다.
 * 정적 경로로 노출하지 않으며 경로 탈출을 차단한다. 로그에 파일 내용이나 경로를 남기지 않는다.
 */
@Component
public class ReportPhotoStorage {

	public static final long MAX_PHOTO_BYTES = 5L * 1024L * 1024L;

	private static final Map<String, String> MIME_TO_EXT = Map.of("image/jpeg", "jpg", "image/jpg", "jpg", "image/png",
			"png", "image/webp", "webp");

	private static final Map<String, String> EXT_TO_MIME = Map.of("jpg", "image/jpeg", "jpeg", "image/jpeg", "png",
			"image/png", "webp", "image/webp");

	private final Path baseDir;

	public ReportPhotoStorage(@Value("${ondongne.upload-dir}") String uploadDir) {
		this.baseDir = Path.of(uploadDir).toAbsolutePath().normalize();
	}

	public StoredPhoto store(long alertId, MultipartFile file) {
		if (file == null || file.isEmpty()) {
			return null;
		}
		if (file.getSize() > MAX_PHOTO_BYTES) {
			throw new BusinessException(ErrorCode.PAYLOAD_TOO_LARGE);
		}
		String contentType = normalizeContentType(file.getContentType());
		String ext = resolveExtension(contentType, file.getOriginalFilename());
		String canonicalMime = EXT_TO_MIME.get(ext);
		if (canonicalMime == null) {
			throw new BusinessException(ErrorCode.UNSUPPORTED_PHOTO_FORMAT);
		}

		String relative = "reports/" + alertId + "/" + UUID.randomUUID() + "." + ext;
		Path target = resolveInside(relative);
		try {
			Files.createDirectories(target.getParent());
			Path temp = Files.createTempFile(target.getParent(), "report-", ".tmp");
			Files.write(temp, file.getBytes());
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("report photo store failed", ex);
		}
		return new StoredPhoto(relative, canonicalMime);
	}

	public Optional<Path> find(String relativePath) {
		if (relativePath == null || relativePath.isBlank()) {
			return Optional.empty();
		}
		try {
			Path resolved = resolveInside(relativePath);
			return Files.isRegularFile(resolved) ? Optional.of(resolved) : Optional.empty();
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

	public int deletePhotosAndAlertDir(long alertId, List<String> relativePaths) {
		int deletedCount = 0;
		if (relativePaths != null) {
			for (String relative : relativePaths) {
				if (deleteQuietly(relative)) {
					deletedCount++;
				}
			}
		}
		try {
			Path alertDir = resolveInside("reports/" + alertId);
			if (Files.isDirectory(alertDir)) {
				try (var stream = Files.list(alertDir)) {
					for (Path child : stream.toList()) {
						if (Files.isRegularFile(child)) {
							if (Files.deleteIfExists(child)) {
								deletedCount++;
							}
						}
					}
				}
				Files.deleteIfExists(alertDir);
			}
		}
		catch (IOException | IllegalArgumentException ignored) {
			// 경보 디렉터리 정리는 최선 노력으로 수행하고 실패가 DB 파기를 되돌리지 않게 한다.
		}
		return deletedCount;
	}

	public boolean deleteQuietly(String relativePath) {
		if (relativePath == null || relativePath.isBlank()) {
			return false;
		}
		try {
			Path target = resolveInside(relativePath);
			return Files.deleteIfExists(target);
		}
		catch (IOException | IllegalArgumentException ex) {
			return false;
		}
	}

	private Path resolveInside(String relativePath) {
		Path resolved = this.baseDir.resolve(relativePath).normalize();
		if (!resolved.startsWith(this.baseDir)) {
			throw new IllegalArgumentException("path outside upload dir");
		}
		return resolved;
	}

	private static String normalizeContentType(String raw) {
		if (raw == null) {
			return "";
		}
		String trimmed = raw.trim().toLowerCase(Locale.ROOT);
		int semi = trimmed.indexOf(';');
		return (semi >= 0) ? trimmed.substring(0, semi).trim() : trimmed;
	}

	private static String resolveExtension(String contentType, String originalFilename) {
		String mimeExt = MIME_TO_EXT.get(contentType);
		String filenameExt = extractFilenameExtension(originalFilename);
		if (mimeExt != null) {
			if (!filenameExt.isEmpty() && !EXT_TO_MIME.containsKey(filenameExt)) {
				throw new BusinessException(ErrorCode.UNSUPPORTED_PHOTO_FORMAT);
			}
			return mimeExt;
		}
		if (!filenameExt.isEmpty() && EXT_TO_MIME.containsKey(filenameExt)) {
			if (contentType.isEmpty() || "application/octet-stream".equals(contentType)) {
				return "jpeg".equals(filenameExt) ? "jpg" : filenameExt;
			}
		}
		throw new BusinessException(ErrorCode.UNSUPPORTED_PHOTO_FORMAT);
	}

	private static String extractFilenameExtension(String filename) {
		if (filename == null || filename.isBlank()) {
			return "";
		}
		int dot = filename.lastIndexOf('.');
		if (dot < 0 || dot == filename.length() - 1) {
			return "";
		}
		return filename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
	}

	public record StoredPhoto(String relativePath, String contentType) {
	}

}
