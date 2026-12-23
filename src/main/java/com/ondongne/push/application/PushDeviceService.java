package com.ondongne.push.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;

import com.ondongne.alert.sync.infra.KakaoGeocoder;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.common.error.ErrorResponse.Reason;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.domain.PushDevice;
import com.ondongne.push.domain.PushServiceHosts;
import com.ondongne.push.infra.PushDeviceRepository;
import com.ondongne.push.infra.VapidSigner;
import com.ondongne.push.infra.WebPushCrypto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;

/**
 * 알림 켜기, 바꾸기, 끄기 (007 contracts/push-api.md 1~4장). 브라우저가 준 알림 주소가 그 휴대폰의 열쇠다. 주소, 키, 동네는
 * 로그에 남기지 않는다.
 */
@Service
public class PushDeviceService {

	private static final Logger log = LoggerFactory.getLogger(PushDeviceService.class);

	private static final int MAX_ENDPOINT = 1000;

	private static final int MAX_REGION_NAME = 60;

	private static final int AUTH_LENGTH = 16;

	private static final Set<Integer> RADIUS_KM = Set.of(1, 2, 3, 5);

	private final PushDeviceRepository devices;

	private final RegisterLimiter limiter;

	private final VapidSigner signer;

	private final KakaoGeocoder geocoder;

	private final PushProperties properties;

	private final Clock clock;

	public PushDeviceService(PushDeviceRepository devices, RegisterLimiter limiter, VapidSigner signer,
			KakaoGeocoder geocoder, PushProperties properties, Clock clock) {
		this.devices = devices;
		this.limiter = limiter;
		this.signer = signer;
		this.geocoder = geocoder;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * 켜거나 바꾼다. 횟수, 입력값, 전달 서비스, 동네 순서로 본다. 앞에서 거절하면 카카오를 부르지 않는다.
	 */
	public PushDevice register(String ip, Registration request) {
		this.limiter.acquire(ip).ifPresent((wait) -> {
			throw new TooManyRegistrationsException(wait);
		});
		if (!this.signer.enabled()) {
			throw new BusinessException(ErrorCode.PUSH_UNAVAILABLE);
		}
		String endpoint = required("endpoint", request.endpoint(), MAX_ENDPOINT);
		String p256dh = publicKey(required("keys.p256dh", request.p256dh(), MAX_ENDPOINT));
		String auth = auth(required("keys.auth", request.auth(), MAX_ENDPOINT));
		String regionCode = required("regionCode", request.regionCode(), 10);
		String regionName = required("regionName", request.regionName(), MAX_REGION_NAME);
		if (request.radiusKm() == null) {
			throw BusinessException.invalidField("radiusKm", Reason.REQUIRED);
		}
		if (!RADIUS_KM.contains(request.radiusKm())) {
			throw BusinessException.invalidField("radiusKm", Reason.OUT_OF_RANGE);
		}
		if (!PushServiceHosts.allows(endpoint, this.properties.getAllowedHosts())) {
			// 새 브라우저가 쓰는 주소를 목록에 더할 수 있게 호스트 이름만 남긴다
			log.info("push register rejected reason=SERVICE host={}", PushServiceHosts.hostOf(endpoint));
			throw new BusinessException(ErrorCode.PUSH_SERVICE_NOT_ALLOWED);
		}
		KakaoGeocoder.Region region = region(regionName).filter((found) -> found.code().equals(regionCode))
			.orElseThrow(() -> new BusinessException(ErrorCode.REGION_NOT_FOUND));
		return this.devices.save(hash(endpoint), endpoint, p256dh, auth, region, request.radiusKm(),
				OffsetDateTime.now(this.clock));
	}

	public Optional<PushDevice> find(String endpoint) {
		return this.devices.findByEndpointHash(hash(required("endpoint", endpoint, MAX_ENDPOINT)));
	}

	/** 휴대폰 정보와 보낸 기록을 지운다. 기능이 꺼져 있거나 이미 없어도 된다. */
	public void turnOff(String endpoint) {
		this.devices.deleteByEndpointHash(hash(required("endpoint", endpoint, MAX_ENDPOINT)));
	}

	/** 관리자가 시연 휴대폰으로 등록하거나 푼다. 누가 했는지는 저장하지도 로그에 남기지도 않는다. */
	public PushDevice setDemoDevice(String endpoint, boolean demoDevice) {
		return this.devices.updateDemoDevice(hash(required("endpoint", endpoint, MAX_ENDPOINT)), demoDevice)
			.orElseThrow(() -> new BusinessException(ErrorCode.PUSH_DEVICE_NOT_FOUND));
	}

	private Optional<KakaoGeocoder.Region> region(String name) {
		try {
			return this.geocoder.findRegion(name);
		}
		catch (IllegalStateException ex) {
			throw new BusinessException(ErrorCode.PUSH_UNAVAILABLE);
		}
	}

	private static String required(String field, String value, int maxLength) {
		if (value == null || value.isBlank()) {
			throw BusinessException.invalidField(field, Reason.REQUIRED);
		}
		if (value.length() > maxLength) {
			throw BusinessException.invalidField(field, Reason.TOO_LARGE);
		}
		return value;
	}

	private static String publicKey(String value) {
		try {
			byte[] raw = WebPushCrypto.decode(value);
			WebPushCrypto.publicKey(raw);
			return WebPushCrypto.encode(raw);
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw BusinessException.invalidField("keys.p256dh", Reason.INVALID_FORMAT);
		}
	}

	private static String auth(String value) {
		try {
			byte[] raw = WebPushCrypto.decode(value);
			if (raw.length == AUTH_LENGTH) {
				return WebPushCrypto.encode(raw);
			}
		}
		catch (IllegalArgumentException ex) {
			// 아래에서 같은 오류로 답한다
		}
		throw BusinessException.invalidField("keys.auth", Reason.INVALID_FORMAT);
	}

	static String hash(String endpoint) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(endpoint.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("SHA-256 not supported", ex);
		}
	}

	/** 등록 요청. 로그에 섞이지 않게 값은 보이지 않는다. */
	public record Registration(String endpoint, String p256dh, String auth, String regionCode, String regionName,
			Integer radiusKm) {

		@Override
		public String toString() {
			return "Registration[***]";
		}

	}

}
