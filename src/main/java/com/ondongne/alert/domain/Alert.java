package com.ondongne.alert.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 경보 (data-model.md {@code alerts}). 실종자 행은 해제 뒤 파기되어 없을 수 있으므로 {@link #getMissingPerson()}은
 * {@code null}일 수 있다.
 *
 * <p>003 수집 경보는 좌표·장소를 모를 수 있어 {@link #getLastSeenLat()}, {@link #getLastSeenLng()},
 * {@link #getLastSeenAddr()}가 {@code null}일 수 있다({@link CoordPrecision#NONE}). 공개 여부는 {@link #getStatus()}와
 * 따로 {@link #getVisibility()}에 둔다.
 */
@Entity
@Table(name = "alerts")
public class Alert {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "alert_id")
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertSource source;

	@Column(name = "is_seed", nullable = false)
	private boolean seed;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertStatus status;

	@Column(length = 100)
	private String regionName;

	@Column(length = 200)
	private String lastSeenAddr;

	@Column(precision = 9, scale = 6)
	private BigDecimal lastSeenLat;

	@Column(precision = 9, scale = 6)
	private BigDecimal lastSeenLng;

	/** 원문. 해제 뒤 파기되면 {@code null}이다(005 data-model.md {@code alerts.raw_message}). */
	@Column(columnDefinition = "text")
	private String rawMessage;

	@Column(nullable = false)
	private OffsetDateTime issuedAt;

	private OffsetDateTime releasedAt;

	/** 발령한 관리자 사용자 ID. auth 도메인에 외래 키를 걸지 않는다. */
	private Long issuedBy;

	/** 긴급재난문자 일련번호. {@code (source, msg_sn)} 유일. */
	@Column(length = 50)
	private String msgSn;

	/** 안전Dream 실종자 번호. {@code (source, safe182_id)} 유일. */
	@Column(name = "safe182_id", length = 50)
	private String safe182Id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AlertVisibility visibility;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private CoordPrecision coordPrecision;

	/** 안전Dream 정상 조회에서 연속으로 빠진 횟수. TEST·DISASTER_SMS는 늘 0. */
	@JdbcTypeCode(SqlTypes.SMALLINT)
	@Column(nullable = false)
	private int missCount;

	/** 출처 응답에서 마지막으로 확인한 시각. */
	private OffsetDateTime lastSeenInSourceAt;

	/** 출처가 준 표시 기한. 없으면 {@code null}. */
	private OffsetDateTime expiresAt;

	/** 연결된 사건. 없으면 단독 경보. */
	private Long incidentId;

	@OneToOne(mappedBy = "alert", fetch = FetchType.LAZY)
	private MissingPerson missingPerson;

	protected Alert() {
	}

	private Alert(AlertSource source, boolean seed, String regionName, String lastSeenAddr, BigDecimal lastSeenLat,
			BigDecimal lastSeenLng, String rawMessage, OffsetDateTime issuedAt, Long issuedBy,
			AlertVisibility visibility, CoordPrecision coordPrecision) {
		this.source = source;
		this.seed = seed;
		this.status = AlertStatus.ACTIVE;
		this.regionName = regionName;
		this.lastSeenAddr = lastSeenAddr;
		this.lastSeenLat = lastSeenLat;
		this.lastSeenLng = lastSeenLng;
		this.rawMessage = rawMessage;
		this.issuedAt = issuedAt;
		this.issuedBy = issuedBy;
		this.visibility = visibility;
		this.coordPrecision = coordPrecision;
		this.missCount = 0;
	}

	/**
	 * 진행 중인 TEST 경보를 만든다. 모의 발령과 시드가 쓴다.
	 */
	public static Alert issueTest(boolean seed, String regionName, String lastSeenAddr, BigDecimal lastSeenLat,
			BigDecimal lastSeenLng, String rawMessage, OffsetDateTime issuedAt, Long issuedBy) {
		return new Alert(AlertSource.TEST, seed, regionName, lastSeenAddr, lastSeenLat, lastSeenLng, rawMessage,
				issuedAt, issuedBy, AlertVisibility.PUBLIC, CoordPrecision.EXACT);
	}

	/**
	 * 공공 출처에서 수집한 진행 중 경보를 만든다(003). 출처가 검증되지 않았으면 {@link AlertVisibility#PENDING_REVIEW},
	 * 검증됐으면 {@link AlertVisibility#PUBLIC}이다(research 4절).
	 * @param sourceKey 긴급재난문자는 일련번호, 안전Dream은 실종자 번호
	 * @param location 좌표와 정확도. {@link CoordPrecision#NONE}이면 위도·경도가 {@code null}이다
	 * @throws IllegalArgumentException TEST 출처, 빈 유일 키, 정확도와 좌표가 맞지 않을 때
	 */
	public static Alert collected(AlertSource source, String sourceKey, boolean sourceVerified, String regionName,
			String lastSeenAddr, Coordinates location, String rawMessage, OffsetDateTime issuedAt,
			OffsetDateTime seenInSourceAt, OffsetDateTime expiresAt) {
		if (source == AlertSource.TEST) {
			throw new IllegalArgumentException("수집 경보는 TEST 출처일 수 없다");
		}
		if (sourceKey == null || sourceKey.isBlank()) {
			throw new IllegalArgumentException("수집 경보는 출처 유일 키가 있어야 한다");
		}
		Alert alert = new Alert(source, false, regionName, lastSeenAddr, location.lat(), location.lng(), rawMessage,
				issuedAt, null, sourceVerified ? AlertVisibility.PUBLIC : AlertVisibility.PENDING_REVIEW,
				location.precision());
		if (source == AlertSource.DISASTER_SMS) {
			alert.msgSn = sourceKey;
		}
		else {
			alert.safe182Id = sourceKey;
		}
		alert.lastSeenInSourceAt = seenInSourceAt;
		alert.expiresAt = expiresAt;
		return alert;
	}

	/**
	 * 경보를 해제한다. 이미 해제된 경보는 그대로 둔다(되돌리지 않는다).
	 */
	public void release(OffsetDateTime releasedAt) {
		if (this.status == AlertStatus.RELEASED) {
			return;
		}
		this.status = AlertStatus.RELEASED;
		this.releasedAt = releasedAt;
	}

	/**
	 * 해제된 경보의 원자료를 비운다(005 research 4). 원문, 장소, 좌표, 지역 이름을 지우고 좌표 정확도를
	 * {@link CoordPrecision#NONE}으로 바꾼다. 상태, 출처 키, 시각, 사건 연결은 남긴다. 다시 불러도 같다.
	 * @throws IllegalStateException 진행 중인 경보일 때
	 */
	public void purgeRawData() {
		if (this.status != AlertStatus.RELEASED) {
			throw new IllegalStateException("진행 중인 경보의 원자료는 비울 수 없다");
		}
		this.rawMessage = null;
		this.lastSeenAddr = null;
		this.lastSeenLat = null;
		this.lastSeenLng = null;
		this.regionName = null;
		this.coordPrecision = CoordPrecision.NONE;
	}


	/**
	 * 장소가 비어 있을 때만 착의 추출이 원문에서 찾은 장소를 넣는다(contracts/appearance-extraction-delta.md 3절). 좌표는
	 * 바꾸지 않는다(대략 위치면 {@code PlaceGeocodeRefiner}가 따로 다시 찾는다). 200자를 넘으면 넣지 않는다.
	 * @return 장소를 넣었는지
	 */
	public boolean fillLastSeenAddr(String place) {
		if (this.lastSeenAddr == null && place != null && !place.isBlank() && place.strip().length() <= 200) {
			this.lastSeenAddr = place.strip();
			return true;
		}
		return false;
	}

	/** 사건에 묶는다(FR-019). 수색 기록은 경보 번호에 걸려 있어 그대로다. */
	public void linkIncident(Long incidentId) {
		this.incidentId = incidentId;
	}

	/** 사건 연결을 푼다(FR-019a). 수색 기록은 건드리지 않는다. */
	public void unlinkIncident() {
		this.incidentId = null;
	}

	public boolean isActive() {
		return this.status == AlertStatus.ACTIVE;
	}

	/** 진행 중이고 시민 상세가 보이는 경보 (contracts/alerts-delta.md 3절 {@code isCitizenVisible}). */
	public boolean isCitizenVisible() {
		return isActive() && this.visibility.isCitizenVisible();
	}

	/** 진행 중이고 새 수색 참여를 받는 경보 (contracts/alerts-delta.md 3절 {@code isJoinable}). */
	public boolean isJoinable() {
		return isActive() && this.visibility.isJoinable();
	}

	void attachMissingPerson(MissingPerson missingPerson) {
		this.missingPerson = missingPerson;
	}

	public Long getId() {
		return this.id;
	}

	public AlertSource getSource() {
		return this.source;
	}

	public boolean isSeed() {
		return this.seed;
	}

	public AlertStatus getStatus() {
		return this.status;
	}

	public String getRegionName() {
		return this.regionName;
	}

	public String getLastSeenAddr() {
		return this.lastSeenAddr;
	}

	public BigDecimal getLastSeenLat() {
		return this.lastSeenLat;
	}

	public BigDecimal getLastSeenLng() {
		return this.lastSeenLng;
	}

	public String getRawMessage() {
		return this.rawMessage;
	}

	public OffsetDateTime getIssuedAt() {
		return this.issuedAt;
	}

	public OffsetDateTime getReleasedAt() {
		return this.releasedAt;
	}

	public Long getIssuedBy() {
		return this.issuedBy;
	}

	public MissingPerson getMissingPerson() {
		return this.missingPerson;
	}

	public String getMsgSn() {
		return this.msgSn;
	}

	public String getSafe182Id() {
		return this.safe182Id;
	}

	public AlertVisibility getVisibility() {
		return this.visibility;
	}

	public CoordPrecision getCoordPrecision() {
		return this.coordPrecision;
	}

	public int getMissCount() {
		return this.missCount;
	}

	public OffsetDateTime getLastSeenInSourceAt() {
		return this.lastSeenInSourceAt;
	}

	public OffsetDateTime getExpiresAt() {
		return this.expiresAt;
	}

	public Long getIncidentId() {
		return this.incidentId;
	}

	/**
	 * 목격지 좌표와 정확도. {@link CoordPrecision#NONE}이면 위도·경도가 모두 {@code null}이고, 그 밖에는 모두 있다.
	 */
	public record Coordinates(BigDecimal lat, BigDecimal lng, CoordPrecision precision) {

		public Coordinates {
			if (precision == null) {
				throw new IllegalArgumentException("좌표 정확도가 없다");
			}
			boolean empty = (lat == null);
			if (empty != (lng == null) || empty != (precision == CoordPrecision.NONE)) {
				throw new IllegalArgumentException("좌표와 정확도가 맞지 않는다");
			}
		}

		public static Coordinates none() {
			return new Coordinates(null, null, CoordPrecision.NONE);
		}

	}

}
