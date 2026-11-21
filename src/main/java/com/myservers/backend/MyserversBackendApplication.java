package com.myservers.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class MyserversBackendApplication{

	public static void main(String[] args) {
		SpringApplication.run(MyserversBackendApplication.class, args);
	}

}
