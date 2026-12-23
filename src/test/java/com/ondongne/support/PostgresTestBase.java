package com.ondongne.support;

import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * DB가 필요한 통합 테스트의 기반. PostgreSQL 16 컨테이너 하나를 테스트 실행 동안 재사용하고, Flyway가 실제
 * 마이그레이션으로 스키마를 만든다. 테스트 픽스처의 좌표와 원문은 모두 가상 값이다.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class PostgresTestBase {

	// 시험 설정이 다른 Spring 컨텍스트마다 연결 풀이 남아, 기본 100개로는 전체 시험에서 모자란다. fsync=off는 원래 기본값이다
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:16"))
		.withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");

	static {
		POSTGRES.start();
	}

	@DynamicPropertySource
	static void datasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

}
