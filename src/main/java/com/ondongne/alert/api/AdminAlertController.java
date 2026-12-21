package com.ondongne.alert.api;

import java.security.Principal;

import com.ondongne.alert.api.dto.MockAlertRequest;
import com.ondongne.alert.api.dto.MockAlertResponse;
import com.ondongne.alert.application.MockAlertService;
import com.ondongne.alert.application.SeedAlertService;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 관리자 모의 발령 API (contracts/admin-alerts.md). 권한은 {@code /api/admin/**}에 걸린 보안 설정이 검사한다
 * (002 base, FR-003).
 */
@RestController
@RequestMapping("/api/admin/alerts/mock")
public class AdminAlertController {

	private final MockAlertService mockAlertService;

	private final SeedAlertService seedAlertService;

	public AdminAlertController(MockAlertService mockAlertService, SeedAlertService seedAlertService) {
		this.mockAlertService = mockAlertService;
		this.seedAlertService = seedAlertService;
	}

	/**
	 * 모의 경보 발령 (S-09). 저장하고 바로 응답하며 착의 추출은 뒤에서 진행한다.
	 */
	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	public MockAlertResponse issue(@Valid @RequestPart("data") MockAlertRequest data,
			@RequestPart(name = "photo", required = false) MultipartFile photo, Principal principal) {
		// 이름은 002가 넣어 주는 숫자 사용자 ID다
		return MockAlertResponse.of(this.mockAlertService.issue(data, photo, Long.valueOf(principal.getName())));
	}

	/**
	 * 시드 경보 다시 만들기 (FR-006a). 진행 중인 시드가 있으면 {@code 409 SEED_ALREADY_ACTIVE}다.
	 */
	@PostMapping("/seed")
	@ResponseStatus(HttpStatus.CREATED)
	public MockAlertResponse recreateSeed() {
		return MockAlertResponse.of(this.seedAlertService.recreate());
	}

}
