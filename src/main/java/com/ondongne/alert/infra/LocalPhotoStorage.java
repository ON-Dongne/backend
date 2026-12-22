package com.ondongne.alert.infra;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 경보 사진을 서버 로컬 폴더 {@code ${ONDONGNE_UPLOAD_DIR}/alerts/{alertId}/}에 저장한다 (research 2-6).
 *
 * <p>정적 경로로 열지 않고 {@code /api/alerts/{id}/photo}가 경보 상태를 확인한 뒤 이 클래스로 읽는다. 저장 결과는
 * 업로드 폴더 기준 상대 경로(예: {@code alerts/12/photo.png})이며 data-model.md
 * {@code missing_persons.photo_path}에 그대로 넣는다. 로그에 경로를 남기지 않는다.
 */
@Component
public class LocalPhotoStorage {

	private static final Set<String> EXTENSIONS = Set.of("jpg", "png", "webp");

	private final Path baseDir;

	public LocalPhotoStorage(@Value("${ondongne.upload-dir}") String uploadDir) {
		this.baseDir = Path.of(uploadDir).toAbsolutePath().normalize();
	}

	/**
	 * 사진을 저장하고 상대 경로를 돌려준다. 같은 경보에 다시 저장하면 덮어쓴다.
	 * @param extension {@code jpg}, {@code png}, {@code webp} 중 하나
	 */
	public String store(long alertId, byte[] content, String extension) {
		String ext = extension.toLowerCase(Locale.ROOT);
		if (!EXTENSIONS.contains(ext)) {
			throw new IllegalArgumentException("unsupported photo extension");
		}
		String relative = "alerts/" + alertId + "/photo." + ext;
		Path target = resolveInside(relative);
		try {
			Files.createDirectories(target.getParent());
			Path temp = Files.createTempFile(target.getParent(), "upload-", ".tmp");
			Files.write(temp, content);
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("photo store failed", ex);
		}
		return relative;
	}

	/**
	 * 상대 경로의 파일을 찾는다. 없거나 업로드 폴더 밖을 가리키면 비어 있다.
	 */
	public Optional<Path> find(String relativePath) {
		if (relativePath == null || relativePath.isBlank()) {
			return Optional.empty();
		}
		try {
			Path path = resolveInside(relativePath);
			return Files.isRegularFile(path) ? Optional.of(path) : Optional.empty();
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

	/**
	 * 업로드 폴더 안의 사진 파일을 지운다(005 contracts/domain-calls.md 3장). 재시도와 확인 파기에서 다시 불러도 된다.
	 * @return 지웠으면 {@code true}, 이미 없으면 {@code false}(성공으로 본다)
	 * @throws IllegalArgumentException 경로가 비었거나 업로드 폴더 밖을 가리킬 때
	 * @throws UncheckedIOException 삭제에 실패했을 때. 메시지에 경로를 넣지 않는다
	 */
	public boolean delete(String relativePath) {
		if (relativePath == null || relativePath.isBlank()) {
			throw new IllegalArgumentException("empty photo path");
		}
		Path path = resolveInside(relativePath);
		if (path.equals(this.baseDir)) {
			throw new IllegalArgumentException("path outside upload dir");
		}
		try {
			return Files.deleteIfExists(path);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("photo delete failed", ex);
		}
	}

	private Path resolveInside(String relativePath) {
		Path resolved = this.baseDir.resolve(relativePath).normalize();
		if (!resolved.startsWith(this.baseDir)) {
			throw new IllegalArgumentException("path outside upload dir");
		}
		return resolved;
	}

}
