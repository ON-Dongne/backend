package com.ondongne.alert.infra;

import java.util.Optional;

import com.ondongne.alert.domain.MissingPerson;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MissingPersonRepository extends JpaRepository<MissingPerson, Long> {

	Optional<MissingPerson> findByAlertId(Long alertId);

}
