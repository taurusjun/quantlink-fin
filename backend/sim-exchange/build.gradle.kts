plugins {
    java
}

description = "quantlink-fin-sim-exchange"

dependencies {
    testImplementation(project(":backend:replay-gateway"))
    testImplementation(project(":backend:synthetic-chain"))
}
