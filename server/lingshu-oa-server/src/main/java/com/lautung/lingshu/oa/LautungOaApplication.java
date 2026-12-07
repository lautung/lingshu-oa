package com.lautung.lingshu.oa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LautungOaApplication {

    public static void main(String[] args) {
        SpringApplication.run(LautungOaApplication.class, args);
    }
}
