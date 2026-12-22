package com.ondongne.alert.infra;

import java.util.Collection;
import java.util.List;

import com.ondongne.alert.domain.ReleasePurgeStep;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 파기 단계 저장소 (005 data-model.md {@code release_purge_steps}). 실행 순서는 {@code PurgeDomain} 선언 순서라 호출하는
 * 쪽이 정렬한다.
 */
public interface ReleasePurgeStepRepository extends JpaRepository<ReleasePurgeStep, ReleasePurgeStep.StepId> {

	List<ReleasePurgeStep> findByReleaseId(Long releaseId);

	List<ReleasePurgeStep> findByReleaseIdIn(Collection<Long> releaseIds);

}
