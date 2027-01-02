plugins {
    java
    id("org.springframework.boot") version "4.1.2"
    id("io.spring.dependency-management") version "1.1.7"
}

description = "quantlink-fin-control-plane"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.4")
    implementation(project(":backend:telemetry"))
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:config"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:reconciliation"))
    implementation(project(":backend:runtime"))
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.testcontainers:postgresql:1.20.4")
    testImplementation("org.testcontainers:junit-jupiter:1.20.4")
    testImplementation(project(":backend:ors-core"))
    testImplementation(project(":backend:sim-exchange"))
    // Contract test: writes a version through the API and then loads it with the
    // runner's own config loader (write path -> read path in one assertion).
    testImplementation(project(":backend:runtime-runner"))
}
