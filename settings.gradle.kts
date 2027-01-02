rootProject.name = "quantlink-fin"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

include(
    ":backend:shared:sbe",
    ":backend:shared:logging",
    ":backend:shared:domain",
    ":backend:shared:aeron",
    ":backend:shared:config",
    ":backend:control-plane",
    ":backend:runtime",
    ":backend:runtime-agent",
    ":backend:runtime-runner",
    ":backend:indicator-engine",
    ":backend:ors-core",
    ":backend:telemetry",
    ":backend:reconciliation",
    ":backend:sim-exchange",
    ":backend:sim-venue",
    ":backend:synthetic-chain",
    ":backend:replay-gateway",
)
