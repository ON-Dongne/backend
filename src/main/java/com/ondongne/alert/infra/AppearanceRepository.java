package com.ondongne.alert.infra;

import java.util.Optional;

import com.ondongne.alert.domain.Appearance;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppearanceRepository extends JpaRepository<Appearance, Long> {

	Optional<Appearance> findByPersonId(Long personId);

}
