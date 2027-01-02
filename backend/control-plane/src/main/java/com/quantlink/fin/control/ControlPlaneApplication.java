package com.quantlink.fin.control;

import com.quantlink.logging.LoggingContext;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ControlPlaneApplication {
    public static void main(String[] args) {
        LoggingContext.install("control-plane");
        SpringApplication.run(ControlPlaneApplication.class, args);
    }
}
