plugins {
    java
}

description = "quantlink-fin-ors-core"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:sim-exchange"))
}
