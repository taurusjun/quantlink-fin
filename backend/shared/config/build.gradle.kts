plugins {
    `java-library`
}

description = "quantlink-fin-config"

dependencies {
    api("org.yaml:snakeyaml:2.6")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
}
