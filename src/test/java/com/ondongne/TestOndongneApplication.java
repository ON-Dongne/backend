package com.ondongne;

import org.springframework.boot.SpringApplication;

public class TestOndongneApplication {

	public static void main(String[] args) {
		SpringApplication.from(OndongneApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
