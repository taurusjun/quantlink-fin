plugins {
    java
    application
}

description = "quantlink-fin-runtime-agent"

application {
    mainClass.set("com.quantlink.fin.agent.RuntimeAgentMain")
}

dependencies {
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    implementation(project(":backend:shared:config"))
}
