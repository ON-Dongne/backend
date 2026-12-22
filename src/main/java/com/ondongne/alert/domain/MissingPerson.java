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
 * 실종자 (data-model.md {@code missing_persons}). 경보 하나에 실종자 하나다. 가린 이름·성별·나이·사진은 선택이다.
 */
@Entity
@Table(name = "missing_persons")
public class MissingPerson {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "person_id")
	private Long id;

	@OneToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "alert_id", nullable = false, unique = true)
	private Alert alert;

	/** 실종 일시. 재난문자에 없으면 {@code null}이고 화면은 "미상"으로 보인다(003). */
	private OffsetDateTime missingAt;

	@Column(length = 20)
	private String nameMasked;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(length = 1)
	private Gender gender;

	@JdbcTypeCode(SqlTypes.SMALLINT)
	private Integer age;

	/** 업로드 폴더 기준 상대 경로. 응답에는 경로 대신 {@code /api/alerts/{id}/photo}만 준다. */
	@Column(length = 300)
	private String photoPath;

	@OneToOne(mappedBy = "person", fetch = FetchType.LAZY)
	private Appearance appearance;

	protected MissingPerson() {
	}

	private MissingPerson(Alert alert, OffsetDateTime missingAt, String nameMasked, Gender gender, Integer age) {
		this.alert = alert;
		this.missingAt = missingAt;
		this.nameMasked = nameMasked;
		this.gender = gender;
		this.age = age;
	}

	public static MissingPerson of(Alert alert, OffsetDateTime missingAt, String nameMasked, Gender gender,
			Integer age) {
		MissingPerson person = new MissingPerson(alert, missingAt, nameMasked, gender, age);
		alert.attachMissingPerson(person);
		return person;
	}

	/**
	 * 비어 있는 항목만 채운다(contracts/appearance-extraction-delta.md 3절). 출처가 준 값은 덮어쓰지 않는다.
	 */
	public void fillUnknown(String nameMasked, Gender gender, Integer age) {
		if (this.nameMasked == null) {
			this.nameMasked = nameMasked;
		}
		if (this.gender == null) {
			this.gender = gender;
		}
		if (this.age == null) {
			this.age = age;
		}
	}

	public void attachPhoto(String photoPath) {
		this.photoPath = photoPath;
	}

	void attachAppearance(Appearance appearance) {
		this.appearance = appearance;
	}

	public Long getId() {
		return this.id;
	}

	public Alert getAlert() {
		return this.alert;
	}

	public OffsetDateTime getMissingAt() {
		return this.missingAt;
	}

	public String getNameMasked() {
		return this.nameMasked;
	}

	public Gender getGender() {
		return this.gender;
	}

	public Integer getAge() {
		return this.age;
	}

	public String getPhotoPath() {
		return this.photoPath;
	}

	public Appearance getAppearance() {
		return this.appearance;
	}

}
