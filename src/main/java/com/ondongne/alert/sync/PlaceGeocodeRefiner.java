package com.ondongne.alert.sync;

import com.ondongne.alert.application.LastSeenPlaceFilledEvent;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.CoordPrecision;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.alert.sync.infra.KakaoGeocoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 긴급재난문자 경보는 장소 칸이 없어 발송 지역으로 대략 위치({@code REGION})가 된다. 착의 추출이 원문에서 목격 장소를 찾아
 * 채우면 그 장소로 한 번 다시 찾아, 찾으면 {@code EXACT}로 바꾸고 못 찾으면 {@code REGION}을 그대로 둔다(FR-013·FR-014,
 * T061). 추출은 경보마다 한 번이라 다시 찾는 것도 한 번이다.
 */
@Component
public class PlaceGeocodeRefiner {

	private static final Logger log = LoggerFactory.getLogger(PlaceGeocodeRefiner.class);

	private final KakaoGeocoder geocoder;

	private final AlertRepository alertRepository;

	private final TransactionTemplate newTransaction;

	public PlaceGeocodeRefiner(KakaoGeocoder geocoder, AlertRepository alertRepository,
			PlatformTransactionManager transactionManager) {
		this.geocoder = geocoder;
		this.alertRepository = alertRepository;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/** 추출 결과가 커밋된 뒤 추출 스레드에서 돈다. 카카오를 기다리는 동안 DB 연결을 잡지 않는다. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onPlaceFilled(LastSeenPlaceFilledEvent event) {
		// 지역은 넘기지 않는다. 장소로 못 찾았을 때 이미 가진 대략 위치를 다시 찾을 까닭이 없다
		Alert.Coordinates found = this.geocoder.locate(event.place(), null);
		if (found.precision() != CoordPrecision.EXACT) {
			log.info("place geocode refine alertId={} result=KEPT_REGION", event.alertId());
			return;
		}
		Integer rows = this.newTransaction.execute((status) -> this.alertRepository
			.refineRegionToExact(event.alertId(), found.lat(), found.lng()));
		log.info("place geocode refine alertId={} result={}", event.alertId(),
				(rows != null && rows > 0) ? "EXACT" : "SKIPPED");
	}

}
