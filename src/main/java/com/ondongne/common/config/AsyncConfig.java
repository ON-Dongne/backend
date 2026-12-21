package com.ondongne.common.config;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 뒤에서 도는 일의 스레드 풀. 지금은 착의 추출만 쓴다 (research 3-2).
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {

	public static final String EXTRACTION_EXECUTOR = "extractionExecutor";

	/**
	 * 추출 전용. 다른 {@code @Async}가 이 풀을 기본으로 쓰지 않게 이름으로만 고르게 한다. 대기열이 차면 발령 요청
	 * 스레드가 직접 추출해, 느려지더라도 착의가 PENDING에 멈춘 경보를 남기지 않는다. 서버를 내릴 때는 진행 중인 추출이
	 * 끝나기를 기다린다.
	 */
	@Bean(name = EXTRACTION_EXECUTOR, defaultCandidate = false)
	public ThreadPoolTaskExecutor extractionExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(2);
		executor.setQueueCapacity(20);
		executor.setThreadNamePrefix("extract-");
		executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(12);
		return executor;
	}

}
