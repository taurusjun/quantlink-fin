plugins {
    java
}

description = "Minimal V2 counterparty indicator engine vertical slice"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation("io.aeron:aeron-archive:1.54.0")
    testImplementation("org.junit.jupiter:junit-jupiter")
}
