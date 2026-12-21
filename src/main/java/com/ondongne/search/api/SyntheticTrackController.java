package com.ondongne.search.api;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.search.api.dto.SyntheticTrackInjectRequest;
import com.ondongne.search.application.SyntheticTrackService;
import com.ondongne.search.application.SyntheticTrackService.DeleteResult;
import com.ondongne.search.application.SyntheticTrackService.InjectCommand;
import com.ondongne.search.application.SyntheticTrackService.InjectResult;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 전용 TEST 경보 합성 참여자 경로 투입 및 삭제 컨트롤러 (C8, T-6).
 */
@RestController
@RequestMapping("/api/admin/alerts")
public class SyntheticTrackController {

	private final SyntheticTrackService syntheticTrackService;

	public SyntheticTrackController(SyntheticTrackService syntheticTrackService) {
		this.syntheticTrackService = syntheticTrackService;
	}

	@PostMapping("/{alertId}/synthetic-tracks")
	public ResponseEntity<InjectResult> inject(@PathVariable long alertId,
			@AuthenticationPrincipal AuthUser admin,
			@Valid @RequestBody SyntheticTrackInjectRequest request) {
		InjectCommand command = new InjectCommand(request.participantCount(), request.pointsPerParticipant(),
				request.centerLat(), request.centerLng(), request.radiusM(), request.seed());
		InjectResult result = this.syntheticTrackService.inject(alertId, admin.userId(), command);
		return ResponseEntity.status(HttpStatus.CREATED).body(result);
	}

	@DeleteMapping("/{alertId}/synthetic-tracks")
	public ResponseEntity<DeleteResult> deleteAll(@PathVariable long alertId) {
		DeleteResult result = this.syntheticTrackService.deleteAll(alertId);
		return ResponseEntity.ok(result);
	}

}
