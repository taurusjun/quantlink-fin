plugins {
    java
}

allprojects {
    group = "com.quantlink.fin"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    apply(plugin = "java")

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    tasks.withType<JavaExec>().configureEach {
        jvmArgs(
            "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
            "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED"
        )
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        systemProperty("LOG_DIR", layout.buildDirectory.dir("test-logs").get().asFile.absolutePath)
        jvmArgs(
            "--add-opens", "java.base/jdk.internal.misc=ALL-UNNAMED",
            "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED"
        )
    }

    dependencies {
        if (path != ":backend:shared:logging") {
            "implementation"(project(":backend:shared:logging"))
        }
        "implementation"("org.slf4j:slf4j-api:2.0.16")
        "testImplementation"(platform("org.junit:junit-bom:5.11.4"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }
}
