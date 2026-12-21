package com.ondongne.alert.domain;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 인상착의 (data-model.md {@code appearances}). 미상은 {@code null}로 둔다. 언어 모델 원본 응답은 저장하지 않고,
 * {@link AppearanceValidator}를 통과한 값만 담는다.
 */
@Entity
@Table(name = "appearances")
public class Appearance {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "appearance_id")
	private Long id;

	@OneToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "person_id", nullable = false, unique = true)
	private MissingPerson person;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private ExtractStatus extractStatus;

	@JdbcTypeCode(SqlTypes.SMALLINT)
	private Integer heightCm;

	@Column(length = 50)
	private String bodyTypeText;

	@Enumerated(EnumType.STRING)
	@Column(length = 10)
	private BodyTypeLevel bodyTypeLevel;

	@Column(length = 100)
	private String top;

	@Column(length = 20)
	private String topColorKey;

	@Column(length = 100)
	private String bottom;

	@Column(length = 20)
	private String bottomColorKey;

	@Column(length = 100)
	private String shoes;

	@Column(length = 20)
	private String shoesColorKey;

	@Column(length = 200)
	private String features;

	/** 원문 대조로 미상이 된 항목 이름, 쉼표 구분. SC-003 확인용. */
	@Column(length = 100)
	private String rejectedFields;

	@Column(length = 50)
	private String model;

	private OffsetDateTime extractedAt;

	protected Appearance() {
	}

	private Appearance(MissingPerson person) {
		this.person = person;
		this.extractStatus = ExtractStatus.PENDING;
	}

	/**
	 * 추출을 기다리는 빈 착의를 만든다.
	 */
	public static Appearance pending(MissingPerson person) {
		Appearance appearance = new Appearance(person);
		person.attachAppearance(appearance);
		return appearance;
	}

	/**
	 * 원문 대조를 거친 결과를 저장한다. 언어 모델 응답을 저장할 때는 경보 상태를 함께 확인하는 조건부 갱신(FR-021)을
	 * 쓰고, 이 메서드는 시드처럼 같은 트랜잭션에서 바로 만드는 경우에 쓴다.
	 */
	public void applySuccess(ValidatedAppearance result, String model, OffsetDateTime extractedAt) {
		this.extractStatus = ExtractStatus.SUCCESS;
		this.heightCm = result.heightCm();
		this.bodyTypeText = result.bodyTypeText();
		this.bodyTypeLevel = result.bodyTypeLevel();
		this.top = result.top();
		this.topColorKey = result.topColorKey();
		this.bottom = result.bottom();
		this.bottomColorKey = result.bottomColorKey();
		this.shoes = result.shoes();
		this.shoesColorKey = result.shoesColorKey();
		this.features = result.features();
		this.rejectedFields = result.rejectedFields().isEmpty() ? null : String.join(",", result.rejectedFields());
		this.model = model;
		this.extractedAt = extractedAt;
	}

	public Long getId() {
		return this.id;
	}

	public MissingPerson getPerson() {
		return this.person;
	}

	public ExtractStatus getExtractStatus() {
		return this.extractStatus;
	}

	public Integer getHeightCm() {
		return this.heightCm;
	}

	public String getBodyTypeText() {
		return this.bodyTypeText;
	}

	public BodyTypeLevel getBodyTypeLevel() {
		return this.bodyTypeLevel;
	}

	public String getTop() {
		return this.top;
	}

	public String getTopColorKey() {
		return this.topColorKey;
	}

	public String getBottom() {
		return this.bottom;
	}

	public String getBottomColorKey() {
		return this.bottomColorKey;
	}

	public String getShoes() {
		return this.shoes;
	}

	public String getShoesColorKey() {
		return this.shoesColorKey;
	}

	public String getFeatures() {
		return this.features;
	}

	public String getRejectedFields() {
		return this.rejectedFields;
	}

	public String getModel() {
		return this.model;
	}

	public OffsetDateTime getExtractedAt() {
		return this.extractedAt;
	}

}
