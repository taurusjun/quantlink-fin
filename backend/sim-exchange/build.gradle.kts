plugins {
    java
}

description = "quantlink-fin-sim-exchange"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    testImplementation(project(":backend:replay-gateway"))
    testImplementation(project(":backend:synthetic-chain"))
}
