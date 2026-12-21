package com.ondongne.alert.infra;

import java.util.Optional;

import com.ondongne.alert.domain.AppMeta;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppMetaRepository extends JpaRepository<AppMeta, String> {

	/**
	 * 트랜잭션이 끝날 때까지 행을 잠근다. 같은 일을 동시에 하지 못하게 할 때 쓴다.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from AppMeta m where m.metaKey = :key")
	Optional<AppMeta> findForUpdate(@Param("key") String key);

}
