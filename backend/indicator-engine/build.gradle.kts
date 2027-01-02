plugins {
    java
    application
}

description = "Minimal V2 counterparty indicator engine vertical slice"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:config"))
    implementation(project(":backend:shared:sbe"))
    implementation("io.aeron:aeron-archive:1.54.0")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    testImplementation("org.junit.jupiter:junit-jupiter")
}

application {
    mainClass.set("com.quantlink.fin.indicator.slice.IndicatorRuntimeMain")
}
