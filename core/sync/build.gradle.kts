// Event log, wire format, sync protocol, sync node and the deterministic network simulation.
// The simulation lives in test fixtures so core:store can run it over SQLite.
plugins {
    `java-test-fixtures`
}

dependencies {
    "api"(project(":core:model"))
    "api"("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    "testImplementation"(project(":core:state"))
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    "testFixturesImplementation"(project(":core:state"))
    "testFixturesImplementation"(kotlin("test"))
}
