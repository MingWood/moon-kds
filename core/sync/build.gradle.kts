// Event log, wire format, sync protocol, sync node and the deterministic network simulation.
dependencies {
    "api"(project(":core:model"))
    "api"("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    "testImplementation"(project(":core:state"))
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
