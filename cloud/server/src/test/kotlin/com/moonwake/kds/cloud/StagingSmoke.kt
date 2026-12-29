package com.moonwake.kds.cloud

import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.model.Fulfillment
import com.moonwake.kds.core.model.Line
import com.moonwake.kds.core.model.LineId
import com.moonwake.kds.core.model.OrderKey
import com.moonwake.kds.core.model.Payload
import com.moonwake.kds.core.model.Source
import com.moonwake.kds.core.model.StationId
import com.moonwake.kds.core.net.CloudTransport
import com.moonwake.kds.core.net.ShopCerts
import com.moonwake.kds.core.sync.InMemoryEventLog
import com.moonwake.kds.core.sync.Replica
import com.moonwake.kds.core.sync.SyncNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * End-to-end check of a deployed Moon Cloud, from outside, as two debug tablets would use it:
 *
 *   ./gradlew :cloud:server:smoke -Pbase=https://<host>
 *
 * Health, login with the debug shop CA, upload with acks, relay between the two, and catching up
 * after going offline. Device ids start with "smoke-", so the rows are easy to spot on staging.
 */
fun main(args: Array<String>) {
    val failed = runBlocking { smoke(args) }
    exitProcess(if (failed == 0) 0 else 1)
}

private suspend fun smoke(args: Array<String>): Int = kotlinx.coroutines.coroutineScope {
    val base = args.firstOrNull() ?: error("usage: StagingSmoke https://host [dev-seed]")
    val seed = args.getOrNull(1) ?: "moonwake-dev-shop-1"
    val relay = URI(base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://").trimEnd('/') + "/kds/relay")
    var failed = 0
    suspend fun check(what: String, timeoutMs: Long = 20_000, ok: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        val passed = withTimeoutOrNull(timeoutMs) { while (!runCatching(ok).getOrDefault(false)) delay(100); true } == true
        println("${if (passed) "PASS" else "FAIL"}  $what (${System.currentTimeMillis() - t0} ms)")
        if (!passed) failed++
    }

    val health = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI("${base.trimEnd('/')}/kds/health")).build(), HttpResponse.BodyHandlers.ofString())
    println("${if (health.statusCode() == 200) "PASS" else "FAIL"}  GET /kds/health -> ${health.statusCode()} ${health.body()}")
    if (health.statusCode() != 200) failed++

    val ca = ShopCerts.devCa(seed)
    val run = System.currentTimeMillis().toString(36)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun tablet(name: String): Pair<SyncNode, CloudTransport> {
        val id = DeviceId("smoke-$name-$run")
        val node = SyncNode(Replica(id, InMemoryEventLog(), System::currentTimeMillis, Random.Default), scope, antiEntropyMs = 500)
        node.start()
        return node to CloudTransport(node, ShopCerts.issue(ca, id), scope, relay, minBackoffMs = 300, maxBackoffMs = 2_000).also { it.start() }
    }
    val (a, ta) = tablet("a")
    val (b, tb) = tablet("b")
    check("both tablets log in with the debug shop certificate") {
        ta.state.value == CloudTransport.State.CONNECTED && tb.state.value == CloudTransport.State.CONNECTED
    }
    if (ta.state.value != CloudTransport.State.CONNECTED) println("      tablet a: ${ta.lastError}")

    val key = OrderKey("tkt:smoke-$run")
    val order = a.emit(
        Payload.OrderReceived(key, Source.PRINTER, "smoke", "Smoke Test", Fulfillment.HERE, listOf(Line(LineId("l0"), "Oat Latte"), Line(LineId("l1"), "Avocado Toast"))),
    )
    check("the cloud acks tablet a's upload") { a.status.value.cloudAck[a.device] >= order.seq }
    check("tablet b gets the order through the relay") { b.replica.log.contains(order.id) }
    val bump = b.emit(Payload.ItemBumped(key, LineId("l0"), StationId("espresso")))
    check("tablet a gets b's bump back") { a.replica.log.contains(bump.id) }

    ta.stop()
    val offline = (1..3).map { a.emit(Payload.ItemChecked(key, LineId("l$it"))) }
    ta.start()
    check("after going offline, a catches up and the cloud acks everything") { a.status.value.cloudAck[a.device] >= offline.last().seq }
    check("and b receives what a did offline") { offline.all { b.replica.log.contains(it.id) } }

    ta.stop(); tb.stop(); scope.cancel()
    println(if (failed == 0) "ALL PASSED ($relay)" else "$failed FAILED")
    failed
}
