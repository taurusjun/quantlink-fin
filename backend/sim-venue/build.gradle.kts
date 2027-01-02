plugins {
    java
    application
}

description = "quantlink-fin standalone simulated venue"

application {
    mainClass.set("com.quantlink.fin.venue.SimVenueMain")
    applicationDefaultJvmArgs = listOf(
        "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED",
    )
}

dependencies {
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    implementation(project(":backend:sim-exchange"))
    // SimOptionChain prices its options with the runtime's carry curve and Black-76
    implementation(project(":backend:runtime"))
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:config"))
    implementation(project(":backend:shared:sbe"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
}
