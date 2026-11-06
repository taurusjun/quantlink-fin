plugins {
    `java-library`
    application
}

description = "quantlink-fin-aeron"

dependencies {
    api("io.aeron:aeron-client:1.54.0")
    implementation("io.aeron:aeron-driver:1.54.0")
    api("org.agrona:agrona:2.1.0")
    implementation(project(":backend:shared:sbe"))
}

application {
    mainClass.set("com.quantlink.fin.aeron.AeronEchoCli")
}

tasks.named<JavaExec>("run") {
    jvmArgs(
        "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED"
    )
}
