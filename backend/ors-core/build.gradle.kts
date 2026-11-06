plugins {
    java
    application
}

description = "quantlink-fin-ors-core"

dependencies {
    implementation(project(":backend:shared:aeron"))
    implementation(project(":backend:shared:sbe"))
    implementation(project(":backend:sim-exchange"))
}

application {
    mainClass.set("com.quantlink.fin.ors.OrsBench")
}

tasks.register<JavaExec>("runBench") {
    group = "application"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.quantlink.fin.ors.OrsBench")
    args = listOf("100000")
}
