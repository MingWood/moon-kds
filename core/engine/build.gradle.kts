// The tablet's engine: durable log + projection + sync node + printer ingest + display numbers.
// Pure JVM, so it is tested here over SQLite (JDBC); the Android app supplies its own SqlDb.
dependencies {
    "api"(project(":core:store"))
    "api"(project(":core:state"))
    "api"(project(":core:ingest"))
    "testRuntimeOnly"("org.xerial:sqlite-jdbc:3.47.1.0")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
