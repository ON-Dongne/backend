package com.ondongne.alert.infra;

import java.util.Optional;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 출처 상태 저장소. 행은 마이그레이션이 미리 넣은 두 개뿐이다.
 */
public interface SourceStateRepository extends JpaRepository<SourceState, AlertSource> {

	/** 관리자 변환 확인이 동시에 두 번 들어와도 한 번만 검증되도록 행을 잠그고 읽는다. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from SourceState s where s.source = :source")
	Optional<SourceState> findByIdForUpdate(@Param("source") AlertSource source);

}
