plugins {
    java
    application
}

description = "quantlink-fin standalone strategy runner"

application {
    mainClass.set("com.quantlink.fin.runner.RuntimeRunnerMain")
    applicationDefaultJvmArgs = listOf(
        "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED",
    )
}

dependencies {
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    implementation(project(":backend:runtime"))
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:shared:config"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation("org.mybatis:mybatis:3.5.19")
    runtimeOnly("org.postgresql:postgresql:42.7.4")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
    // the one-day replay needs a multi-megabyte export; without the variable
    // the test skips itself, so an ordinary build stays self-contained
    systemProperty("panel.replay",
        providers.environmentVariable("QF_PANEL_REPLAY").orElse("").get())
    // the multi-day centre replay: export in, one JSON line per centre minute out
    systemProperty("panel.centerReplay",
        providers.environmentVariable("QF_PANEL_CENTER_REPLAY").orElse("").get())
    systemProperty("panel.centerReplayOut",
        providers.environmentVariable("QF_PANEL_CENTER_REPLAY_OUT").orElse("").get())
    maxHeapSize = "2g"
}
