package com.ondongne.alert.infra;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 출처 상태 저장소. 행은 마이그레이션이 미리 넣은 두 개뿐이다.
 */
public interface SourceStateRepository extends JpaRepository<SourceState, AlertSource> {

}
