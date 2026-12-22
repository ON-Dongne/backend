package com.ondongne.alert.release;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.domain.ReleasePurgeStep;
import com.ondongne.alert.infra.AlertReleaseRepository;
import com.ondongne.alert.infra.ReleasePurgeStepRepository;
import com.ondongne.alert.release.AlertReleaseService.ReleaseView;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 005 해제 감사 이력 (US4, contracts/admin-release.md 3장). 최근 해제 순(해제 시각, 같으면 해제 번호 내림차순)으로 한 쪽씩
 * 읽는다. 해제 기록과 단계 행만 읽고 경보 원자료는 보지 않는다(FR-019).
 */
@Service
public class ReleaseHistoryService {

	/** 한 쪽에 줄 수 있는 가장 많은 건수. */
	public static final int MAX_SIZE = 100;

	private final AlertReleaseRepository releaseRepository;

	private final ReleasePurgeStepRepository stepRepository;

	public ReleaseHistoryService(AlertReleaseRepository releaseRepository, ReleasePurgeStepRepository stepRepository) {
		this.releaseRepository = releaseRepository;
		this.stepRepository = stepRepository;
	}

	/**
	 * 해제 이력 한 쪽. 단계는 ALERT, SEARCH, DENSITY, REPORT 순이다.
	 * @param page 0부터
	 * @param size 1~{@link #MAX_SIZE}
	 * @param status 이 상태만. {@code null}이면 전부
	 */
	@Transactional(readOnly = true)
	public HistoryPage history(int page, int size, PurgeStatus status) {
		Page<AlertRelease> result = this.releaseRepository.findHistory(status, PageRequest.of(page, size));
		List<AlertRelease> releases = result.getContent();
		Map<Long, List<ReleasePurgeStep>> steps = releases.isEmpty() ? Map.of()
				: this.stepRepository.findByReleaseIdIn(releases.stream().map(AlertRelease::getId).toList())
					.stream()
					.collect(Collectors.groupingBy(ReleasePurgeStep::getReleaseId));
		List<ReleaseView> views = releases.stream()
			.map((release) -> new ReleaseView(release,
					steps.getOrDefault(release.getId(), List.of())
						.stream()
						.sorted(Comparator.comparing(ReleasePurgeStep::getDomain))
						.toList()))
			.toList();
		return new HistoryPage(views, result.getTotalElements());
	}

	/** 이력 한 쪽과 전체 건수. */
	public record HistoryPage(List<ReleaseView> items, long total) {
	}

}
