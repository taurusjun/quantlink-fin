plugins {
    java
}

description = "quantlink-fin-runtime"

dependencies {
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:telemetry"))
}
