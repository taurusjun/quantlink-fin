plugins {
    java
}

description = "quantlink-fin-replay-gateway"

dependencies {
    implementation(project(":backend:shared:aeron"))
}
