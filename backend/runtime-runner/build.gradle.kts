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
    testImplementation(project(":backend:sim-venue"))
    testImplementation(project(":backend:sim-exchange"))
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

// Builds a chain's quote centre from a historical export, so a panel starts READY:
//   ./gradlew :backend:runtime-runner:centerWarmup --args="<export.csv> <QF_PANEL_CENTER_DIR>"
tasks.register<JavaExec>("centerWarmup") {
    group = "application"
    description = "Warms a chain's quote centre up from historical quotes (CenterWarmupMain)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.quantlink.fin.runner.panel.CenterWarmupMain")
    maxHeapSize = "2g"
}

// Capacity check of the panel on historical quotes of every exported chain (PanelStressMain):
//   ./gradlew :backend:runtime-runner:panelStress --args="<root> 20261103,20261104,20261105 --speed 10"
tasks.register<JavaExec>("panelStress") {
    group = "verification"
    description = "Replays every exported chain through one panel engine and measures the threads (PanelStressMain)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.quantlink.fin.runner.panel.PanelStressMain")
    maxHeapSize = "3g"
}

// Backtest of the vol_reversion strategy on a historical export, cross-price matcher in place of the ORS:
//   ./gradlew :backend:runtime-runner:volrevReplay --args="--csv <export.csv> --multiplier <m> --out <dir>"
tasks.register<JavaExec>("volrevReplay") {
    group = "verification"
    description = "Replays an export through the vol_reversion strategy with a cross-price matcher (VolRevReplayMain)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.quantlink.fin.runner.volrev.VolRevReplayMain")
    maxHeapSize = "4g"
}
