package com.ondongne.alert.infra;

import com.ondongne.alert.domain.Incident;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 사건 저장소.
 */
public interface IncidentRepository extends JpaRepository<Incident, Long> {

}
