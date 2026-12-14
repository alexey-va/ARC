rootProject.name = "ARC"

include(":arc-staff-spells-api")
include(":arc-dungeons-api", ":arc-dungeons")

providers.gradleProperty("arcCoreDir").orNull?.let(::file)?.let { arcCoreDir ->
    require(arcCoreDir.resolve("settings.gradle.kts").isFile) {
        "arcCoreDir must point to an arc-core checkout"
    }
    includeBuild(arcCoreDir) {
        dependencySubstitution {
            listOf(
                "arc-core",
                "arc-core-ai",
                "arc-core-integration-testing",
                "arc-core-logging",
                "arc-core-metrics",
                "arc-core-menu",
                "arc-core-paper",
                "arc-core-paper-api",
                "arc-core-paper-menu",
                "arc-core-paper-testing",
                "arc-core-redis",
                "arc-core-sql",
                "arc-core-telemetry",
            ).forEach { artifact ->
                substitute(module("ru.ruscrafting.arc:$artifact")).using(project(":$artifact"))
            }
        }
    }
}

include(":arc-onboarding-api")
include(":arc-aurora-api")
include(":arc-aurora")

include(":arc-garden")
