package com.quantlink.fin.control;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.logging.LoggingContext;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ControlPlaneApplication {
    public static void main(String[] args) {
        LoggingContext.install("control-plane");
        DeployEnvironment deployEnvironment = DeployEnvironment.current();
        deployEnvironment.validateDatabaseUrl(System.getenv("QF_PG_URL"));
        deployEnvironment.validateClickHouseDb(System.getenv("QF_CLICKHOUSE_DB"));
        deployEnvironment.validateLogDir(System.getenv("LOG_DIR"));
        SpringApplication.run(ControlPlaneApplication.class, args);
    }
}
