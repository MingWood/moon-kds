rootProject.name = "moon-kds"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// Pure-Kotlin core (WS-4). No Android or JVM-only APIs in main source sets,
// so the same code can run on the tablets and in cloud-server (D-008, §7.5.4).
include(":core:model", ":core:state", ":core:sync", ":core:ingest")
