package com.ondongne.alert.infra;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.ondongne.alert.domain.Appearance;
import com.ondongne.alert.domain.BodyTypeLevel;
import com.ondongne.alert.domain.ExtractStatus;
import com.ondongne.alert.domain.ValidatedAppearance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppearanceRepository extends JpaRepository<Appearance, Long> {

	Optional<Appearance> findByPersonId(Long personId);

	/**
	 * 원문 대조를 거친 추출 결과를 저장한다. 착의가 아직 {@code PENDING}이고 경보가 진행 중일 때만 쓴다(FR-021).
	 * @return 갱신된 행 수. 0이면 그사이 해제됐거나 이미 끝난 추출이므로 결과를 버린다
	 */
	default int completeIfPending(Long alertId, ValidatedAppearance result, String model,
			OffsetDateTime extractedAt) {
		return finishIfPending(alertId, ExtractStatus.SUCCESS, result.heightCm(), result.bodyTypeText(),
				result.bodyTypeLevel(), result.top(), result.topColorKey(), result.bottom(), result.bottomColorKey(),
				result.shoes(), result.shoesColorKey(), result.features(),
				result.rejectedFields().isEmpty() ? null : String.join(",", result.rejectedFields()), model,
				extractedAt);
	}

	/**
	 * 추출 실패를 저장한다. 조건과 반환값은 {@link #completeIfPending}과 같다.
	 */
	default int failIfPending(Long alertId, String model, OffsetDateTime extractedAt) {
		return finishIfPending(alertId, ExtractStatus.FAILED, null, null, null, null, null, null, null, null, null,
				null, null, model, extractedAt);
	}

	@Modifying
	@Query("""
			update Appearance a
			set a.extractStatus = :status, a.heightCm = :heightCm, a.bodyTypeText = :bodyTypeText,
				a.bodyTypeLevel = :bodyTypeLevel, a.top = :top, a.topColorKey = :topColorKey, a.bottom = :bottom,
				a.bottomColorKey = :bottomColorKey, a.shoes = :shoes, a.shoesColorKey = :shoesColorKey,
				a.features = :features, a.rejectedFields = :rejectedFields, a.model = :model,
				a.extractedAt = :extractedAt
			where a.extractStatus = com.ondongne.alert.domain.ExtractStatus.PENDING
				and exists (select p.id from MissingPerson p
					where p.id = a.person.id and p.alert.id = :alertId
						and p.alert.status = com.ondongne.alert.domain.AlertStatus.ACTIVE)
			""")
	int finishIfPending(@Param("alertId") Long alertId, @Param("status") ExtractStatus status,
			@Param("heightCm") Integer heightCm, @Param("bodyTypeText") String bodyTypeText,
			@Param("bodyTypeLevel") BodyTypeLevel bodyTypeLevel, @Param("top") String top,
			@Param("topColorKey") String topColorKey, @Param("bottom") String bottom,
			@Param("bottomColorKey") String bottomColorKey, @Param("shoes") String shoes,
			@Param("shoesColorKey") String shoesColorKey, @Param("features") String features,
			@Param("rejectedFields") String rejectedFields, @Param("model") String model,
			@Param("extractedAt") OffsetDateTime extractedAt);

}
