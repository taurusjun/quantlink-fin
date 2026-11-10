plugins {
    java
    application
}

application {
    mainClass.set("com.quantlink.fin.replay.ReplayCli")
    applicationDefaultJvmArgs = listOf(
        "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED",
    )
}

description = "quantlink-fin-replay-gateway"

dependencies {
    implementation(project(":backend:shared:aeron"))
    testImplementation(project(":backend:sim-venue"))
    testImplementation(project(":backend:sim-exchange"))
}
