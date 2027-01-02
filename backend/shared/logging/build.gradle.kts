plugins {
    `java-library`
}

dependencies {
    api("org.slf4j:slf4j-api:2.0.16")
    api("ch.qos.logback:logback-classic:1.5.20")
    api("net.logstash.logback:logstash-logback-encoder:9.0")

    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
}
