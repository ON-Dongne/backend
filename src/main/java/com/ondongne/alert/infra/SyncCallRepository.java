package com.ondongne.alert.infra;

import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SyncCall;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 호출 기록 저장소.
 */
public interface SyncCallRepository extends JpaRepository<SyncCall, Long> {

	/** 관제 화면용 최근 기록. */
	List<SyncCall> findTop20BySourceOrderByStartedAtDesc(AlertSource source);

	/** 보관 기한(30일)이 지난 기록을 지운다. */
	@Modifying
	@Query("delete from SyncCall c where c.startedAt < :before")
	int deleteStartedBefore(@Param("before") OffsetDateTime before);

}
