package com.myservers.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
@org.springframework.scheduling.annotation.EnableAsync
public class MyserversBackendApplication{

	public static void main(String[] args) {
		SpringApplication.run(MyserversBackendApplication.class, args);
	}

}
