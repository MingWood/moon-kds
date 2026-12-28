// LAN sync transport: WebSocket over mutual TLS on port 7443 (Java-WebSocket, runs on Android),
// plus the shop CA helper that issues each tablet's certificate (BouncyCastle).
dependencies {
    "api"(project(":core:sync"))
    "implementation"("org.java-websocket:Java-WebSocket:1.5.7")
    "api"("org.bouncycastle:bcpkix-jdk18on:1.79")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// Real sockets: a hang should fail the test, not the build.
tasks.withType<Test>().configureEach {
    systemProperty("junit.jupiter.execution.timeout.default", "90s")
}
