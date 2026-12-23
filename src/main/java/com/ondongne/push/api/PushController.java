package com.ondongne.push.api;

import com.ondongne.push.api.dto.PushConfigResponse;
import com.ondongne.push.api.dto.PushEndpointRequest;
import com.ondongne.push.api.dto.PushSubscriptionRequest;
import com.ondongne.push.api.dto.PushSubscriptionResponse;
import com.ondongne.push.application.PushDeviceService;
import com.ondongne.push.application.TooManyRegistrationsException;
import com.ondongne.push.infra.VapidSigner;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 우리 동네 경보 알림 켜기, 바꾸기, 끄기 (007 contracts/push-api.md, 비로그인 허용). 로그인 토큰이 붙어 와도 쓰지 않는다.
 */
@RestController
@RequestMapping("/api/push")
public class PushController {

	private final PushDeviceService service;

	private final VapidSigner signer;

	public PushController(PushDeviceService service, VapidSigner signer) {
		this.service = service;
		this.signer = signer;
	}

	@GetMapping("/config")
	public ResponseEntity<PushConfigResponse> config() {
		return noStore(new PushConfigResponse(this.signer.enabled(), this.signer.publicKey()));
	}

	@PutMapping("/subscription")
	public ResponseEntity<PushSubscriptionResponse> register(@RequestBody PushSubscriptionRequest body,
			HttpServletRequest request, HttpServletResponse response) {
		try {
			return noStore(PushSubscriptionResponse.on(this.service.register(clientIp(request), body.toRegistration())));
		}
		catch (TooManyRegistrationsException ex) {
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, ex.retryAfter().toSeconds())));
			throw ex;
		}
	}

	@PostMapping("/subscription/status")
	public ResponseEntity<PushSubscriptionResponse> status(@RequestBody PushEndpointRequest body) {
		return noStore(this.service.find(body.endpoint())
			.map(PushSubscriptionResponse::on)
			.orElseGet(PushSubscriptionResponse::off));
	}

	@PostMapping("/subscription/off")
	public ResponseEntity<Void> off(@RequestBody PushEndpointRequest body) {
		this.service.turnOff(body.endpoint());
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	/** nginx가 직접 적는 값을 쓴다. {@code X-Forwarded-For}의 앞부분은 보낸 쪽이 지어낼 수 있다. */
	private static String clientIp(HttpServletRequest request) {
		String realIp = request.getHeader("X-Real-IP");
		return (realIp != null && !realIp.isBlank()) ? realIp.strip() : request.getRemoteAddr();
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
