package com.ondongne.alert.infra;

import com.ondongne.alert.domain.AppMeta;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppMetaRepository extends JpaRepository<AppMeta, String> {

}
