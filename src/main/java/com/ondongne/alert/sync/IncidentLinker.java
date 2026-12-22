package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.Incident;
import com.ondongne.alert.domain.MissingPerson;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.IncidentRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 두 출처 경보의 사건 연결 (tasks T037, data-model.md {@code alerts.incident_id}·{@code incidents}, research 3-5,
 * FR-019·019a).
 * <ul>
 * <li>자동 연결: 새 경보와 다른 출처의 진행 중 단독 경보가 가린 이름, 성별, 나이, 실종 날짜, 지역(시군구) 다섯 가지가 모두 비어
 * 있지 않고 같으며 그런 후보가 딱 하나일 때만 {@code AUTO} 사건으로 묶는다. 후보가 둘 이상이면 근거가 부족하다고 보고 묶지 않는다</li>
 * <li>관리자 연결·풀기: 관제 화면이 부른다. 풀 때 경보만 단독으로 돌리고 수색 기록·제보는 건드리지 않는다(수색은 경보 번호에 걸려
 * 있다)</li>
 * </ul>
 * 한 사건에는 출처마다 경보 하나까지다. 이름·나이 같은 값은 로그에 남기지 않는다.
 */
@Component
public class IncidentLinker {

	private static final Logger log = LoggerFactory.getLogger(IncidentLinker.class);

	private final AlertRepository alertRepository;

	private final IncidentRepository incidentRepository;

	private final Clock clock;

	public IncidentLinker(AlertRepository alertRepository, IncidentRepository incidentRepository, Clock clock) {
		this.alertRepository = alertRepository;
		this.incidentRepository = incidentRepository;
		this.clock = clock;
	}

	/**
	 * 새 수집 경보를 다섯 가지가 모두 같은 다른 출처 경보와 자동으로 묶는다. 수집 트랜잭션 안에서 부른다.
	 * @param person 방금 저장한 그 경보의 실종자
	 * @return 묶었으면 {@code true}
	 */
	@Transactional
	public boolean linkIfMatching(Alert alert, MissingPerson person) {
		AlertSource other = otherSource(alert.getSource());
		if (other == null || alert.getIncidentId() != null || !hasAllKeys(alert, person)) {
			return false;
		}
		List<Alert> matches = this.alertRepository
			.findLinkCandidates(other, person.getNameMasked(), person.getGender(), person.getAge())
			.stream()
			.filter((candidate) -> hasAllKeys(candidate, candidate.getMissingPerson()))
			.filter((candidate) -> missingDate(candidate.getMissingPerson()).equals(missingDate(person)))
			.filter((candidate) -> sigungu(candidate.getRegionName()).equals(sigungu(alert.getRegionName())))
			.toList();
		if (matches.size() != 1) {
			if (matches.size() > 1) {
				log.info("incident auto link skipped alertId={} candidates={}", alert.getId(), matches.size());
			}
			return false;
		}
		Incident incident = this.incidentRepository.save(Incident.auto(OffsetDateTime.now(this.clock)));
		alert.linkIncident(incident.getId());
		matches.get(0).linkIncident(incident.getId());
		log.info("incident auto linked incidentId={} alertIds={},{}", incident.getId(), alert.getId(),
				matches.get(0).getId());
		return true;
	}

	/**
	 * 관리자가 두 수집 경보를 같은 사건으로 묶는다(FR-019a).
	 * @throws BusinessException 경보가 없거나 해제됐으면 {@code ALERT_NOT_FOUND}, 같은 출처·TEST·이미 묶인 경보면
	 * {@code INVALID_INPUT}
	 */
	@Transactional
	public Incident linkByAdmin(long alertId, long otherAlertId, long adminId) {
		Alert first = activeAlert(alertId);
		Alert second = activeAlert(otherAlertId);
		if (otherSource(first.getSource()) != second.getSource() || first.getIncidentId() != null
				|| second.getIncidentId() != null) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		Incident incident = this.incidentRepository.save(Incident.byAdmin(adminId, OffsetDateTime.now(this.clock)));
		first.linkIncident(incident.getId());
		second.linkIncident(incident.getId());
		log.info("incident admin linked incidentId={} alertIds={},{} adminId={}", incident.getId(), alertId,
				otherAlertId, adminId);
		return incident;
	}

	/**
	 * 관리자가 경보의 사건 연결을 푼다(FR-019a). 경보가 하나만 남는 사건은 지우고 남은 경보도 단독으로 돌린다. 수색 기록·제보는
	 * 건드리지 않는다.
	 * @throws BusinessException 경보가 없으면 {@code ALERT_NOT_FOUND}, 묶여 있지 않으면 {@code INVALID_INPUT}
	 */
	@Transactional
	public void unlink(long alertId) {
		Alert alert = this.alertRepository.findById(alertId)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
		Long incidentId = alert.getIncidentId();
		if (incidentId == null) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		alert.unlinkIncident();
		List<Alert> remaining = this.alertRepository.findByIncidentId(incidentId)
			.stream()
			.filter((other) -> !other.getId().equals(alertId))
			.toList();
		if (remaining.size() <= 1) {
			remaining.forEach(Alert::unlinkIncident);
			this.alertRepository.flush();
			this.incidentRepository.deleteById(incidentId);
		}
		log.info("incident unlinked incidentId={} alertId={}", incidentId, alertId);
	}

	private Alert activeAlert(long alertId) {
		return this.alertRepository.findById(alertId)
			.filter(Alert::isActive)
			.orElseThrow(() -> new BusinessException(ErrorCode.ALERT_NOT_FOUND));
	}

	/** 수집 출처의 짝 출처. TEST는 연결하지 않는다. */
	static AlertSource otherSource(AlertSource source) {
		return switch (source) {
			case SAFE182 -> AlertSource.DISASTER_SMS;
			case DISASTER_SMS -> AlertSource.SAFE182;
			case TEST -> null;
		};
	}

	private static boolean hasAllKeys(Alert alert, MissingPerson person) {
		return alert.isActive() && person != null && person.getNameMasked() != null && person.getGender() != null
				&& person.getAge() != null && person.getMissingAt() != null && sigungu(alert.getRegionName()) != null;
	}

	private static LocalDate missingDate(MissingPerson person) {
		return person.getMissingAt().atZoneSameInstant(TimeConfig.KST).toLocalDate();
	}

	/**
	 * 지역 이름의 시·도와 시군구 두 마디. "서울특별시 가상구 가상동"과 "서울특별시 가상구"는 같다. 두 마디가 안 되면 {@code null}.
	 */
	static String sigungu(String region) {
		if (region == null) {
			return null;
		}
		String[] words = region.strip().split("\\s+");
		if (words.length < 2) {
			return null;
		}
		return words[0] + " " + words[1];
	}

}
