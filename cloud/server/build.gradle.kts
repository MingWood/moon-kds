// Moon Cloud server (§7.4): one more sync peer with a Postgres log, read models for Moonbase,
// the Square webhook receiver, and the relay between tablets. Runs as its own container.
plugins { application }

val ktor = "3.0.3"

dependencies {
    "implementation"(project(":core:net"))
    "implementation"(project(":core:state"))
    "implementation"("io.ktor:ktor-server-core:$ktor")
    "implementation"("io.ktor:ktor-server-netty:$ktor")
    "implementation"("io.ktor:ktor-server-websockets:$ktor")
    "implementation"("org.postgresql:postgresql:42.7.4")
    "implementation"("com.zaxxer:HikariCP:6.2.1")
    "implementation"("org.flywaydb:flyway-core:10.22.0")
    "implementation"("org.flywaydb:flyway-database-postgresql:10.22.0")
    "implementation"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    "runtimeOnly"("ch.qos.logback:logback-classic:1.5.12")
    "testImplementation"("io.zonky.test:embedded-postgres:2.1.0")
    "testImplementation"(enforcedPlatform("io.zonky.test.postgres:embedded-postgres-binaries-bom:16.6.0"))
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

application {
    mainClass.set("com.moonwake.kds.cloud.CloudServerKt")
    applicationName = "moon-kds-cloud"
}

tasks.withType<Test>().configureEach {
    systemProperty("junit.jupiter.execution.timeout.default", "120s")
}

// Checks a deployed server from outside: ./gradlew :cloud:server:smoke -Pbase=https://<host>
tasks.register<JavaExec>("smoke") {
    group = "verification"
    description = "End-to-end check of a deployed Moon Cloud (health, login, upload, relay, catch-up)."
    classpath = project.the<SourceSetContainer>()["test"].runtimeClasspath
    mainClass.set("com.moonwake.kds.cloud.StagingSmokeKt")
    args(providers.gradleProperty("base").getOrElse("http://127.0.0.1:8090"))
}
