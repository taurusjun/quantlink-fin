plugins {
    java
    application
}

application {
    mainClass.set("com.quantlink.fin.sim.SimExchangeAeronMain")
    applicationDefaultJvmArgs = listOf(
        "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED",
    )
}

description = "quantlink-fin-sim-exchange"

dependencies {
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:config"))
    implementation(project(":backend:shared:sbe"))
    testImplementation(project(":backend:replay-gateway"))
    testImplementation(project(":backend:synthetic-chain"))
}
