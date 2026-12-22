package com.ondongne.admin.api.dto;

import java.util.List;

/** 같은 사건으로 묶을 두 경보 (contracts/admin-sync.md 4절). */
public record LinkIncidentRequest(List<Long> alertIds) {

}
