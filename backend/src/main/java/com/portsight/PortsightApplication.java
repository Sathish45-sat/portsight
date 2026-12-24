package com.portsight;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.time.ZoneId;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class PortsightApplication {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    public static void main(String[] args) {
        SpringApplication.run(PortsightApplication.class, args);
    }

    @Bean
    public Clock clock() {
        return Clock.system(IST_ZONE);
    }
}
