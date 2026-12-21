package com.ondongne.alert.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.Gender;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

/**
 * 모의 발령 입력의 {@code data} 파트 (contracts/admin-alerts.md). 규칙은 data-model.md {@code alerts}와
 * {@code missing_persons}를 따르고, {@code missingAt}이 현재 시각 이전이어야 한다는 규칙을 더한다.
 *
 * <p>좌표와 원문이 들어 있으므로 로그에 남기지 않는다(FR-025).
 */
public record MockAlertRequest(
		@NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal lastSeenLat,
		@NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal lastSeenLng,
		@NotBlank @Size(max = 200) String lastSeenAddr,
		@NotBlank @Size(max = 1000) String rawMessage,
		@NotNull @PastOrPresent OffsetDateTime missingAt,
		@Valid Person missingPerson) {

	/**
	 * 실종자 기본 정보. 모두 선택이고 넣지 않으면 화면에 미상으로 보인다(FR-002).
	 */
	public record Person(@Size(max = 20) String nameMasked, Gender gender, @Min(0) @Max(120) Integer age) {

		static final Person UNKNOWN = new Person(null, null, null);

		public Person {
			nameMasked = (nameMasked == null || nameMasked.isBlank()) ? null : nameMasked.strip();
		}

		@Override
		public String toString() {
			return "Person[masked]";
		}

	}

	public Person personOrUnknown() {
		return (this.missingPerson != null) ? this.missingPerson : Person.UNKNOWN;
	}

	@Override
	public String toString() {
		return "MockAlertRequest[masked]";
	}

}
