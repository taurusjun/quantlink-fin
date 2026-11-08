plugins {
    java
    application
}

description = "quantlink-fin-runtime-agent"

application {
    mainClass.set("com.quantlink.fin.agent.RuntimeAgentMain")
}

dependencies {
    implementation(project(":backend:shared:config"))
}
