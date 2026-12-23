package com.ondongne.push.api;

import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse.Reason;
import com.ondongne.push.api.dto.DemoDeviceRequest;
import com.ondongne.push.api.dto.PushCountsResponse;
import com.ondongne.push.api.dto.PushSubscriptionResponse;
import com.ondongne.push.application.PushCountService;
import com.ondongne.push.application.PushDeviceService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시연 휴대폰 등록과 보낸 대수 (007 contracts/push-api.md 5, 6장, 관리자만).
 */
@RestController
@RequestMapping("/api/admin/push")
public class AdminPushController {

	private final PushDeviceService deviceService;

	private final PushCountService countService;

	public AdminPushController(PushDeviceService deviceService, PushCountService countService) {
		this.deviceService = deviceService;
		this.countService = countService;
	}

	@PutMapping("/demo-device")
	public ResponseEntity<PushSubscriptionResponse> demoDevice(@RequestBody DemoDeviceRequest body) {
		if (body.demoDevice() == null) {
			throw BusinessException.invalidField("demoDevice", Reason.REQUIRED);
		}
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(PushSubscriptionResponse.on(this.deviceService.setDemoDevice(body.endpoint(), body.demoDevice())));
	}

	@GetMapping("/alerts/{alertId}")
	public ResponseEntity<PushCountsResponse> counts(@PathVariable long alertId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.countService.counts(alertId));
	}

}
