package com.ondongne.alert.release;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.alert.infra.MissingPersonRepository;
import com.ondongne.alert.release.step.StepResult;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 005 경보 쪽 원자료 파기 (research 4, FR-008, FR-009). 해제된 경보에만 쓴다.
 * <ol>
 * <li>실종자 사진 파일을 지운다. 파일이 없으면 지운 것으로 본다. 삭제가 실패하면 예외를 던지고 DB는 건드리지 않는다.</li>
 * <li>같은 트랜잭션에서 실종자 행을 지운다. 착의({@code appearances})는 외래 키 CASCADE로 함께 지워진다.</li>
 * <li>경보 행의 원문, 장소, 좌표, 지역 이름을 비우고 좌표 정확도를 {@code NONE}으로 바꾼다. 출처 레코드 번호와 상태, 시각은
 * 남긴다(003 upsert가 해제된 경보를 되살리지 않게).</li>
 * </ol>
 * 여러 번 불러도 같고, 두 번째부터는 0건이다. 스스로 커밋한다.
 */
@Service
public class AlertPurgeService {

	private final AlertRepository alertRepository;

	private final MissingPersonRepository personRepository;

	private final LocalPhotoStorage photoStorage;

	public AlertPurgeService(AlertRepository alertRepository, MissingPersonRepository personRepository,
			LocalPhotoStorage photoStorage) {
		this.alertRepository = alertRepository;
		this.personRepository = personRepository;
		this.photoStorage = photoStorage;
	}

	/**
	 * @return 지운 사진 파일 수, 실종자 행 수, 착의 행 수의 합과 {@code photos=,persons=,appearances=} 내역
	 * @throws IllegalStateException 경보가 없거나 아직 진행 중일 때
	 * @throws java.io.UncheckedIOException 사진 삭제가 실패했을 때(DB는 그대로)
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public StepResult purge(long alertId) {
		Alert alert = this.alertRepository.findByIdForUpdate(alertId)
			.orElseThrow(() -> new IllegalStateException("파기할 경보가 없다"));
		if (alert.getStatus() != AlertStatus.RELEASED) {
			throw new IllegalStateException("진행 중인 경보는 파기하지 않는다");
		}
		int photos = 0;
		for (String path : this.personRepository.findPhotoPathsByAlertId(alertId)) {
			if (this.photoStorage.delete(path)) {
				photos++;
			}
		}
		int appearances = this.personRepository.countAppearancesByAlertId(alertId);
		int persons = this.personRepository.deleteAllByAlertId(alertId);
		alert.purgeRawData();
		return new StepResult(photos + persons + appearances,
				"photos=" + photos + ",persons=" + persons + ",appearances=" + appearances);
	}

}
