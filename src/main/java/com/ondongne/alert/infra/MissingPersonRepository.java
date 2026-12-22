package com.ondongne.alert.infra;

import java.util.List;
import java.util.Optional;

import com.ondongne.alert.domain.MissingPerson;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MissingPersonRepository extends JpaRepository<MissingPerson, Long> {

	Optional<MissingPerson> findByAlertId(Long alertId);

	/** 005 경보 쪽 파기: 지울 사진의 상대 경로. 엔터티를 읽지 않아 뒤의 일괄 삭제와 영속성 문맥이 엇갈리지 않는다. */
	@Query(value = "select photo_path from missing_persons where alert_id = :alertId and photo_path is not null",
			nativeQuery = true)
	List<String> findPhotoPathsByAlertId(@Param("alertId") long alertId);

	/** 005 경보 쪽 파기: 지울 착의 행 수. {@code appearances}는 실종자 삭제에 따라 CASCADE로 지워진다. */
	@Query(value = """
			select count(*) from appearances a
			join missing_persons p on p.person_id = a.person_id
			where p.alert_id = :alertId
			""", nativeQuery = true)
	int countAppearancesByAlertId(@Param("alertId") long alertId);

	/** 005 경보 쪽 파기: 실종자 행을 지운다(착의는 CASCADE). 이미 없으면 0이다. */
	@Modifying(flushAutomatically = true)
	@Query(value = "delete from missing_persons where alert_id = :alertId", nativeQuery = true)
	int deleteAllByAlertId(@Param("alertId") long alertId);

}
