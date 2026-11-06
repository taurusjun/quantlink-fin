plugins {
    java
}

description = "quantlink-fin-runtime"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:telemetry"))
}
