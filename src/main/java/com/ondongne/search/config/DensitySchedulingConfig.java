package com.ondongne.search.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 진행 중 수색 세션의 밀집도 성숙 지연(이탈 후 대기 시간 경과) 주기 스윕 스케줄링 설정.
 * 테스트 환경에서는 {@code ondongne.density.maturation-sweep-enabled=false}로 비활성화한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "ondongne.density.maturation-sweep-enabled", havingValue = "true", matchIfMissing = true)
public class DensitySchedulingConfig {

}
