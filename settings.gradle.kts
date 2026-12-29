rootProject.name = "moon-kds"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

// Pure-Kotlin core (WS-4). No Android or JVM-only APIs in main source sets,
// so the same code can run on the tablets and in cloud-server (D-008, §7.5.4).
// core:printer uses java.net sockets, which Android supports; everything else is pure Kotlin.
include(":core:model", ":core:state", ":core:sync", ":core:store", ":core:net", ":core:ingest", ":core:printer", ":core:engine")

// Moon Cloud (§7.4): Ktor server on the Moonbase EC2 boxes, reusing the core unchanged.
include(":cloud:server")

// Android app: included only where an Android SDK is configured, so the core builds anywhere.
if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }) include(":app")
