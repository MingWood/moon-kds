package com.moonwake.kds.cloud

import com.moonwake.kds.core.model.DefaultConfig
import com.moonwake.kds.core.model.DeviceId
import com.moonwake.kds.core.net.CloudAuth
import com.moonwake.kds.core.net.CloudTransport
import com.moonwake.kds.core.sync.Link
import com.moonwake.kds.core.sync.Replica
import com.moonwake.kds.core.sync.SyncNode
import com.moonwake.kds.core.sync.Wire
import com.moonwake.kds.core.sync.WireException
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import com.moonwake.kds.core.sync.Frame as SyncFrame

/** Everything the server needs, read from the environment by [Settings.fromEnv]. */
data class Settings(
    val jdbcUrl: String,
    val dbUser: String,
    val dbPassword: String,
    /** The shop CA certificate (public). Tablets prove they hold a certificate it issued. */
    val shopCa: X509Certificate,
    /** Public port, behind Nginx: /kds/relay and /kds/health only. */
    val port: Int = 8080,
    /** Internal API for Moonbase on the Compose network; never proxied by Nginx. */
    val internalPort: Int = 8081,
    /** Where the internal API listens. 0.0.0.0 inside a container; 127.0.0.1 with host networking. */
    val internalHost: String = "0.0.0.0",
    /** Bearer token Moonbase sends to the internal API. Null disables the internal API. */
    val internalToken: String?,
    val zone: ZoneId = ZoneId.of("America/Los_Angeles"),
    /** How much history the relay serves to a tablet that is behind (the cloud keeps it all). */
    val relayWindowMs: Long = 36 * 3_600_000L,
    val dbPoolSize: Int = 5,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Settings {
            fun need(k: String) = env[k]?.takeIf { it.isNotBlank() } ?: error("$k is not set")
            val ca = env["KDS_SHOP_CA_PEM"]?.takeIf { it.isNotBlank() }?.let { CloudAuth.readPem(it) }
                ?: env["KDS_SHOP_CA_FILE"]?.takeIf { it.isNotBlank() }?.let { CloudAuth.readPem(java.io.File(it).readText()) }
                ?: env["KDS_DEV_SHOP_SEED"]?.takeIf { it.isNotBlank() }?.let { com.moonwake.kds.core.net.ShopCerts.devCa(it).cert }
                ?: error("set KDS_SHOP_CA_PEM or KDS_SHOP_CA_FILE (or KDS_DEV_SHOP_SEED on staging only)")
            return Settings(
                jdbcUrl = need("KDS_DB_URL"),
                dbUser = need("KDS_DB_USER"),
                dbPassword = env["KDS_DB_PASSWORD"] ?: env["KDS_DB_PASSWORD_FILE"]?.let { java.io.File(it).readText().trim() }
                    ?: error("set KDS_DB_PASSWORD or KDS_DB_PASSWORD_FILE"),
                shopCa = ca,
                port = env["KDS_PORT"]?.toInt() ?: 8080,
                internalPort = env["KDS_INTERNAL_PORT"]?.toInt() ?: 8081,
                internalHost = env["KDS_INTERNAL_HOST"]?.takeIf { it.isNotBlank() } ?: "0.0.0.0",
                internalToken = env["KDS_INTERNAL_TOKEN"]?.takeIf { it.isNotBlank() }
                    ?: env["KDS_INTERNAL_TOKEN_FILE"]?.let { java.io.File(it).readText().trim() },
                zone = env["KDS_SHOP_ZONE"]?.let { ZoneId.of(it) } ?: ZoneId.of("America/Los_Angeles"),
                relayWindowMs = env["KDS_RELAY_WINDOW_HOURS"]?.toLong()?.times(3_600_000L) ?: (36 * 3_600_000L),
                dbPoolSize = env["KDS_DB_POOL"]?.toInt() ?: 5,
            )
        }
    }
}

/**
 * Moon Cloud (§7.4): one more peer in the shop's sync mesh, with a durable Postgres log.
 * Tablets connect to /kds/relay, prove who they are ([CloudAuth]), then speak the same sync
 * frames as on the LAN. So the cloud is, at once, the upload target (it acks only what is
 * committed), the long-term store, and a relay between tablets that can't see each other.
 */
class CloudServer(private val settings: Settings, private val now: () -> Long = System::currentTimeMillis) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(CloudServer::class.java)
    val ds: HikariDataSource = HikariDataSource(
        HikariConfig().apply {
            jdbcUrl = settings.jdbcUrl
            username = settings.dbUser
            password = settings.dbPassword
            maximumPoolSize = settings.dbPoolSize
            schema = SCHEMA
            poolName = "kds"
            // Start even if the database is still coming up; /kds/health reports it.
            initializationFailTimeout = -1
        },
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var log: PgEventLog
        private set
    lateinit var readModel: ReadModel
        private set
    lateinit var node: SyncNode
        private set
    private val connected = ConcurrentHashMap<DeviceId, Long>()
    private var public: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null
    private var internal: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null

    /** Runs migrations, then opens the log and the read model, then the HTTP ports. */
    fun start(wait: Boolean = false) {
        migrate(ds)
        log = PgEventLog(ds)
        readModel = ReadModel(ds, log, settings.zone, DefaultConfig.config)
        val replica = Replica(CloudTransport.CLOUD, RelayLog(log, settings.relayWindowMs, now), now, Random.Default, readModel::onStored)
        node = SyncNode(replica, scope, now)
        node.start()
        readModel.start(scope)
        internal = settings.internalToken?.let { token -> embeddedServer(Netty, port = settings.internalPort, host = settings.internalHost) { internalApi(token) }.start(false) }
        public = embeddedServer(Netty, port = settings.port) { publicApi() }.start(wait)
    }

    val publicPort: Int get() = kotlinx.coroutines.runBlocking { public!!.engine.resolvedConnectors().first().port }

    override fun close() {
        runCatching { public?.stop(500, 2_000) }
        runCatching { internal?.stop(500, 2_000) }
        scope.cancel()
        ds.close()
    }

    private fun Application.publicApi() {
        install(WebSockets) {
            pingPeriod = 20.seconds
            timeout = 45.seconds
            maxFrameSize = 8L * 1024 * 1024
        }
        routing {
            get("/kds/health") {
                val db = runCatching { ds.query("SELECT 1") { it.getInt(1) }.single() == 1 }.getOrDefault(false)
                val body = """{"status":"${if (db) "ok" else "db_down"}","db":$db,"connected":${connected.size}}"""
                call.respondText(body, ContentType.Application.Json, if (db) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable)
            }
            webSocket("/kds/relay") {
                val nonce = CloudAuth.newNonce()
                send(Frame.Text(CloudAuth.challenge(nonce)))
                val answer = withTimeoutOrNull(10.seconds) { (incoming.receiveCatching().getOrNull() as? Frame.Text)?.readText() }
                val who = answer?.let { CloudAuth.verify(it, nonce, settings.shopCa) }
                if (who == null || who == CloudTransport.CLOUD || isRevoked(who)) {
                    close(CloseReason(4403, "not a shop device"))
                    return@webSocket
                }
                send(Frame.Text(CloudAuth.OK))
                val address = call.request.header("X-Forwarded-For")?.substringBefore(',')?.trim() ?: call.request.origin.remoteHost
                recordSeen(who, address, answer)
                val ws = this
                val frames = Channel<SyncFrame>(Channel.UNLIMITED)
                val link = object : Link {
                    override val remote: DeviceId = who
                    override val incoming = frames
                    override suspend fun send(frame: SyncFrame) = ws.outgoing.send(Frame.Text(Wire.encodeFrame(frame)))
                    override fun close() { frames.close(); ws.outgoing.close() }
                }
                connected[who] = now()
                logger.info("{} connected from {}", who, address)
                val served = node.attach(link)
                try {
                    for (f in incoming) {
                        if (f !is Frame.Text) continue
                        try {
                            frames.trySend(Wire.decodeFrame(f.readText()))
                        } catch (_: WireException) {
                            close(CloseReason(4400, "bad frame"))
                            break
                        }
                    }
                } finally {
                    frames.close()
                    served.join()
                    connected.remove(who)
                    runCatching { recordSeen(who, address, null) }
                    logger.info("{} disconnected", who)
                }
            }
        }
    }

    private fun Application.internalApi(token: String) {
        val expected = "Bearer $token".toByteArray()
        routing {
            get("/internal/status") {
                val got = call.request.header("Authorization")?.toByteArray() ?: ByteArray(0)
                if (!MessageDigest.isEqual(got, expected)) return@get call.respondText("unauthorized", status = HttpStatusCode.Unauthorized)
                val vv = Wire.vvJson(log.versionVector())
                val devices = ds.query("SELECT device, last_seen, revoked FROM devices ORDER BY device") {
                    val d = it.getString(1)
                    """{"device":"$d","last_seen":"${it.getTimestamp(2).toInstant()}","revoked":${it.getBoolean(3)},"connected":${connected.containsKey(DeviceId(d))}}"""
                }
                call.respondText("""{"cloud_vv":$vv,"events":${log.size()},"devices":[${devices.joinToString(",")}]}""", ContentType.Application.Json)
            }
        }
    }

    private fun isRevoked(d: DeviceId): Boolean =
        ds.query("SELECT revoked FROM devices WHERE device = ?", d.value) { it.getBoolean(1) }.singleOrNull() == true

    private fun recordSeen(d: DeviceId, address: String, auth: String?) {
        val cert = auth?.let { Regex(""""cert":"([^"]+)"""").find(it)?.groupValues?.get(1) }?.let {
            CloudAuth.readPem("-----BEGIN CERTIFICATE-----\n$it\n-----END CERTIFICATE-----")
        }
        ds.update(
            "INSERT INTO devices(device, last_address, cert_serial, cert_expires) VALUES (?, ?, ?, ?) " +
                "ON CONFLICT (device) DO UPDATE SET last_seen = now(), last_address = excluded.last_address, " +
                "cert_serial = COALESCE(excluded.cert_serial, devices.cert_serial), cert_expires = COALESCE(excluded.cert_expires, devices.cert_expires)",
            d.value, address, cert?.serialNumber?.toString(16), cert?.notAfter?.let { java.sql.Timestamp(it.time) },
        )
    }

    companion object {
        const val SCHEMA = "kds"

        /** Applies the migrations in db/migration, only inside the kds schema. */
        fun migrate(ds: DataSource) {
            Flyway.configure()
                .dataSource(ds)
                .schemas(SCHEMA)
                .defaultSchema(SCHEMA)
                .createSchemas(true)
                .locations("classpath:db/migration")
                .load()
                .migrate()
        }
    }
}

fun main() {
    val server = CloudServer(Settings.fromEnv())
    Runtime.getRuntime().addShutdownHook(Thread { server.close() })
    server.start(wait = true)
}
