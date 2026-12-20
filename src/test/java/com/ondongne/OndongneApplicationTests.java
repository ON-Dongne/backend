package com.ondongne;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.application.SeedInitializer;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.domain.AppMeta;
import com.ondongne.alert.domain.BodyTypeLevel;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.infra.AppMetaRepository;
import com.ondongne.alert.infra.LocalPhotoStorage;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2 기반 확인: Flyway 스키마와 엔티티가 맞고(ddl-auto=validate), 첫 실행 시드가 한 번만 생기며, 시각이
 * +09:00으로 나간다.
 */
@DisplayName("서버 기반")
class OndongneApplicationTests extends PostgresTestBase {

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	AppMetaRepository appMetaRepository;

	@Autowired
	AlertQueryService alertQueryService;

	@Autowired
	SeedInitializer seedInitializer;

	@Autowired
	LocalPhotoStorage photoStorage;

	@Autowired
	JsonMapper jsonMapper;

	@Test
	@Transactional
	@DisplayName("첫 실행에 진행 중 시드 1건과 해제 시드 1건이 생긴다")
	void seedIsCreatedOnFirstRun() {
		assertThat(this.appMetaRepository.existsById(AppMeta.SEED_INITIALIZED)).isTrue();

		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		assertThat(active).filteredOn(Alert::isSeed).hasSize(1);
		Alert seed = active.stream().filter(Alert::isSeed).findFirst().orElseThrow();
		assertThat(seed.getSource()).isEqualTo(AlertSource.TEST);
		assertThat(seed.getMissingPerson().getMissingAt()).isBefore(seed.getIssuedAt());
		assertThat(this.photoStorage.find(seed.getMissingPerson().getPhotoPath())).isPresent();

		var appearance = seed.getMissingPerson().getAppearance();
		assertThat(appearance.getExtractStatus()).isEqualTo(ExtractStatus.SUCCESS);
		assertThat(appearance.getHeightCm()).isEqualTo(170);
		assertThat(appearance.getBodyTypeLevel()).isEqualTo(BodyTypeLevel.THIN);
		assertThat(appearance.getTopColorKey()).isEqualTo("black");
		assertThat(appearance.getBottomColorKey()).isEqualTo("navy");
		assertThat(appearance.getShoes()).isNull();
		assertThat(appearance.getRejectedFields()).isNull();

		List<Alert> released = this.alertRepository.findWithDetailsByStatus(AlertStatus.RELEASED);
		assertThat(released).filteredOn(Alert::isSeed).hasSize(1);
		assertThat(released.get(0).getMissingPerson()).isNull();
		assertThat(released.get(0).getReleasedAt()).isNotNull();
	}

	@Test
	@DisplayName("다시 시작해도 시드를 또 만들지 않는다")
	void seedIsNotRecreatedOnRestart() throws Exception {
		long before = this.alertRepository.count();

		this.seedInitializer.run(null);

		assertThat(this.alertRepository.count()).isEqualTo(before);
	}

	@Test
	@DisplayName("isActive는 진행 중 경보만 true이고 해제·없는 경보는 구별 없이 false다")
	void isActive() {
		Long activeId = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE).get(0).getId();
		Long releasedId = this.alertRepository.findWithDetailsByStatus(AlertStatus.RELEASED).get(0).getId();

		assertThat(this.alertQueryService.isActive(activeId)).isTrue();
		assertThat(this.alertQueryService.isActive(releasedId)).isFalse();
		assertThat(this.alertQueryService.isActive(999_999L)).isFalse();
	}

	@Test
	@DisplayName("JSON 시각은 +09:00 ISO 8601이다")
	void jsonTimeIsKst() {
		OffsetDateTime utc = OffsetDateTime.of(2026, 12, 21, 5, 5, 0, 0, ZoneOffset.UTC);

		String json = this.jsonMapper.writeValueAsString(Map.of("at", utc));

		assertThat(json).isEqualTo("{\"at\":\"2026-12-21T14:05:00+09:00\"}");
	}

}
