package com.nextthing.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class NextThingAuthApplication {
    public static void main(String[] args) {
        SpringApplication.run(NextThingAuthApplication.class, args);
    }
}
