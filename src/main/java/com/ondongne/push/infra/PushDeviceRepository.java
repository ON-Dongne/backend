package com.ondongne.push.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.push.domain.PushDevice;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC 기반 {@code push_devices} 저장소 (007 data-model.md 1장).
 */
@Repository
public class PushDeviceRepository {

	private final JdbcTemplate jdbcTemplate;

	public PushDeviceRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * 등록하거나 바꾼다. {@code demo_device}는 그대로 두고, {@code region_set_at}은 동네나 거리가 달라질 때만 바꾼다. 앱을 열 때 다시
	 * 등록한 휴대폰이 기다리던 경보에서 빠지지 않게 하기 위해서다.
	 */
	public PushDevice save(String endpointHash, String endpoint, String p256dh, String auth, KakaoGeocoder.Region region,
			int radiusKm, OffsetDateTime now) {
		return this.jdbcTemplate.queryForObject("""
				INSERT INTO push_devices AS d
				    (endpoint_hash, endpoint, p256dh, auth, region_code, region_name, region_lat, region_lng, radius_km,
				     region_set_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (endpoint_hash) DO UPDATE SET
				    p256dh = EXCLUDED.p256dh,
				    auth = EXCLUDED.auth,
				    region_code = EXCLUDED.region_code,
				    region_name = EXCLUDED.region_name,
				    region_lat = EXCLUDED.region_lat,
				    region_lng = EXCLUDED.region_lng,
				    radius_km = EXCLUDED.radius_km,
				    region_set_at = CASE
				        WHEN d.region_code = EXCLUDED.region_code AND d.radius_km = EXCLUDED.radius_km THEN d.region_set_at
				        ELSE EXCLUDED.region_set_at
				    END
				RETURNING *
				""", (rs, rowNum) -> map(rs), endpointHash, endpoint, p256dh, auth, region.code(), region.name(),
				region.lat(), region.lng(), radiusKm, now);
	}

	public Optional<PushDevice> findByEndpointHash(String endpointHash) {
		return this.jdbcTemplate
			.query("SELECT * FROM push_devices WHERE endpoint_hash = ?", (rs, rowNum) -> map(rs), endpointHash)
			.stream()
			.findFirst();
	}

	/** 보낸 기록도 함께 지워진다({@code ON DELETE CASCADE}). */
	public int deleteByEndpointHash(String endpointHash) {
		return this.jdbcTemplate.update("DELETE FROM push_devices WHERE endpoint_hash = ?", endpointHash);
	}

	/** 더 받을 수 없는 휴대폰을 지운다. 보낸 기록도 함께 지워진다. */
	public boolean deleteById(long deviceId) {
		return this.jdbcTemplate.update("DELETE FROM push_devices WHERE device_id = ?", deviceId) > 0;
	}

	/** 시연 휴대폰 표시를 바꾼다. 누가 바꿨는지는 남기지 않는다. 알림을 켜지 않은 휴대폰이면 빈 값이다. */
	public Optional<PushDevice> updateDemoDevice(String endpointHash, boolean demoDevice) {
		return this.jdbcTemplate
			.query("UPDATE push_devices SET demo_device = ? WHERE endpoint_hash = ? RETURNING *", (rs, rowNum) -> map(rs),
					demoDevice, endpointHash)
			.stream()
			.findFirst();
	}

	static PushDevice map(ResultSet rs) throws SQLException {
		return new PushDevice(rs.getLong("device_id"), rs.getString("endpoint_hash"), rs.getString("endpoint"),
				rs.getString("p256dh"), rs.getString("auth"), rs.getString("region_code"), rs.getString("region_name"),
				rs.getBigDecimal("region_lat"), rs.getBigDecimal("region_lng"), rs.getInt("radius_km"),
				rs.getBoolean("demo_device"), TimeConfig.toKst(rs.getObject("region_set_at", OffsetDateTime.class)));
	}

}
