package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.sync.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.assertThrows

class RelayIntegrationTest {
    private val database = TestDatabase()
    private val db = database.db
    private var now = 1_800_000_000_000L
    private val identity = Identity.generate()
    private lateinit var f: RelayFixture
    @Before fun before() {
        db.migrate(); db.fence(identity.serverId, "original")
        f = RelayFixture(db, identity) { now }
    }
    @After fun after() = database.close()

    @Test fun responseCodesAndAggregateCountersAgreeForRejectedListRequests() = testApplication {
        val account = f.account("Synthetic errors")
        val metrics = RelayMetrics(db)
        application { relayModule(f.relay, operations = metrics, webIdentity = f.web) }
        val invalidId = client.put("/api/lists/not-a-uuid") {
            bearerAuth(account.bearer); contentType(ContentType.Application.Json); setBody("{}")
        }
        assertThat(invalidId.status.value).isEqualTo(400)
        assertThat(invalidId.bodyAsText()).contains("\"code\":\"invalid\"")
        val oversized = client.post("/api/lists/${uuid()}/intents") {
            bearerAuth(account.bearer); contentType(ContentType.Application.Json); setBody("x".repeat(2 * 1024 * 1024 + 1))
        }
        assertThat(oversized.status.value).isEqualTo(413)
        assertThat(oversized.bodyAsText()).contains("too_large")
        val denied = client.get("/api/lists/changes")
        assertThat(denied.status.value).isEqualTo(401)
        val rendered = metrics.render()
        assertThat(rendered).contains("usuals_requests_total 3")
        assertThat(rendered).contains("usuals_request_client_errors_total 3")
        assertThat(rendered).contains("usuals_request_server_errors_total 0")
    }

    @Test fun normalStartupAndRestorePreflightRejectUnsupportedSchemaWithoutChangingEitherBoundary() {
        db.checkSchema()
        val directory = java.nio.file.Files.createTempDirectory("usuals-schema-fence")
        val file = directory.resolve("fence"); val original = uuid()
        java.nio.file.Files.writeString(file, original)
        try {
            db.transaction { c -> c.execute("INSERT INTO schema_migration SELECT max(version)+1,'future' FROM schema_migration") }
            assertThat(assertThrows(IllegalStateException::class.java) { db.checkSchema() }.message).isEqualTo("migration_mismatch")
            assertThrows(IllegalStateException::class.java) { RestoreFence.apply(db, identity.serverId, file) }
            assertThat(java.nio.file.Files.readString(file)).isEqualTo(original)
            java.nio.file.Files.delete(file)
            assertThrows(IllegalStateException::class.java) { RestoreFence.apply(db, identity.serverId, file) }
            assertThat(java.nio.file.Files.exists(file)).isFalse()
            db.transaction { c -> c.execute("DELETE FROM schema_migration WHERE version=6"); c.execute("UPDATE schema_migration SET checksum='changed' WHERE version=1") }
            assertThrows(IllegalStateException::class.java) { db.checkSchema() }
            assertThrows(IllegalStateException::class.java) { RestoreFence.apply(db, identity.serverId, file) }
            assertThat(java.nio.file.Files.exists(file)).isFalse()
            assertThat(db.transaction { c -> c.query("SELECT checksum FROM schema_migration WHERE version=1") { it.getString(1) }.single() }).isEqualTo("changed")
            val checksum = Wire.hash(checkNotNull(javaClass.getResourceAsStream("/db/001_relay.sql")).use { it.readBytes() })
            db.transaction { it.execute("UPDATE schema_migration SET checksum=? WHERE version=1", checksum) }
            java.nio.file.Files.writeString(file, original)
            assertThrows(IllegalStateException::class.java) { RestoreFence.apply(db, Identity.generate().serverId, file) }
            assertThat(java.nio.file.Files.readString(file)).isEqualTo(original)
        } finally { java.nio.file.Files.deleteIfExists(file); java.nio.file.Files.delete(directory) }
    }
    @Test fun aVersionSevenDatabaseDropsTheHouseholdRelayAndKeepsAccounts() {
        TestDatabase().use { old ->
            old.pool.connection.use { c ->
                c.autoCommit = true
                c.execute("CREATE TABLE schema_migration (version integer PRIMARY KEY, checksum text NOT NULL)")
                for ((version, name) in listOf("001_relay", "002_web_identity", "003_local_identity", "004_web_household", "005_connection_ai", "006_pairing_v2", "007_connection_offer").withIndex()) {
                    val sql = checkNotNull(javaClass.getResourceAsStream("/db/$name.sql")).use { it.readBytes() }
                    c.createStatement().use { it.execute(sql.decodeToString()) }
                    c.execute("INSERT INTO schema_migration VALUES (?,?)", version + 1, Wire.hash(sql))
                }
                c.execute("INSERT INTO relay_meta VALUES (1,?,'original')", Wire.decode(identity.serverId, 32))
                c.execute("INSERT INTO household VALUES (?,?,1,?,?,false)", id(uuid()), ByteArray(32), ByteArray(32), ByteArray(1))
                c.execute("INSERT INTO web_user(id,issuer,subject,display_name,created_at,last_login_at) VALUES (?,?,'s','Kept',0,0)", id(uuid()), WebIdentityConfig.LOCAL_ISSUER)
            }
            old.db.migrate(); old.db.checkSchema(); old.db.fence(identity.serverId, "original")
            old.db.transaction { c ->
                assertThat(c.query("SELECT display_name FROM web_user") { it.getString(1) }).containsExactly("Kept")
                assertThat(c.query("SELECT to_regclass('household') IS NULL AND to_regclass('list') IS NOT NULL") { it.getBoolean(1) }.single()).isTrue()
            }
        }
    }
    @Test fun moreSlowSendersThanSlotsCannotBlockCatchUp() = testApplication {
        val account = f.account("Synthetic")
        application { relayModule(f.relay, webIdentity = f.web) }
        coroutineScope {
            val held = List(9) { io.ktor.utils.io.ByteChannel() }
            // Pairing needs no account and has no rate limit before its body; the others upload to a list.
            val senders = held.flatMapIndexed { index, channel -> listOf("/v1/connect", "/api/lists/${uuid()}/intents").map { path ->
                async { runCatching { client.post(path) {
                    bearerAuth(account.bearer)
                    setBody(object : io.ktor.http.content.OutgoingContent.ReadChannelContent() {
                        override val contentType = ContentType.Application.Json
                        override fun readFrom(): io.ktor.utils.io.ByteReadChannel = channel
                    })
                } } }
            } }
            try {
                delay(300)
                repeat(5) { assertThat(withTimeout(2000) { client.get("/api/lists/changes") { bearerAuth(account.bearer) } }.status.value).isEqualTo(200) }
            } finally { held.forEach { it.cancel(null) }; senders.forEach { it.cancelAndJoin() } }
        }
    }
    @Test fun aFullServerStaysReadyAndItsOwnTimeLimitAnswersTheUsualJsonError() = testApplication {
        val account = f.account("Synthetic")
        application { relayModule(f.relay, webIdentity = f.web, requestMillis = 1500) }
        suspend fun read() = client.get("/api/lists/changes") { bearerAuth(account.bearer) }
        assertThat(read().status.value).isEqualTo(200)
        coroutineScope {
            val requests = db.source.connection.use { holder ->
                holder.execute("LOCK TABLE list_counter IN ACCESS EXCLUSIVE MODE")
                try {
                    // Two reads wait for the table and the rest behind them, so eight of these keep the slots.
                    List(12) { async { read() } }.also { pending ->
                        withTimeout(10000) { while (pending.count { it.isCompleted } < 4) delay(5) }
                        assertThat(client.get("/auth/config").status.value).isEqualTo(503)
                        assertThat(client.get("/readyz").status.value).isEqualTo(200)
                        assertThat(pending.count { it.isActive }).isEqualTo(8)
                        delay(1600)
                    }
                } finally { holder.rollback() }
            }
            for (response in requests.awaitAll()) {
                assertThat(response.status.value).isEqualTo(503)
                assertThat(response.bodyAsText()).isEqualTo("{\"code\":\"unavailable\"}")
            }
        }
    }
    @Test fun phonesCanReadTheCodeOfARateLimitedAnswer() = testApplication {
        application { relayModule(f.relay, webIdentity = f.web) }
        suspend fun connect() = client.post("/v1/connect") {
            contentType(ContentType.Application.Json)
            setBody(Wire.json.encodeToString(ConnectStart.serializer(), ConnectStart(SyncCrypto.device().publicKeys, Wire.hash(ByteArray(32)))))
        }
        repeat(10) { assertThat(connect().status.value).isEqualTo(200) }
        val refused = connect()
        assertThat(refused.status.value).isEqualTo(429)
        assertThat(refused.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
        assertThat(ConnectionClient.decode<ServiceError>(refused.bodyAsText().toByteArray()).code).isEqualTo("rate_limited")
    }

    @Test fun heldUploadBodiesCannotBlockCatchUp() = testApplication {
        val account = f.account("Synthetic")
        application { relayModule(f.relay, webIdentity = f.web) }
        coroutineScope {
            // One anonymous sender and two signed-in ones, as many as there are list-work permits.
            val held = List(3) { io.ktor.utils.io.ByteChannel() }
            val senders = held.mapIndexed { index, channel ->
                async {
                    client.put("/api/lists/${uuid()}") {
                        bearerAuth(if (index == 0) Wire.encode(ByteArray(32)) else account.bearer)
                        setBody(object : io.ktor.http.content.OutgoingContent.ReadChannelContent() {
                            override val contentType = ContentType.Application.Json
                            override fun readFrom(): io.ktor.utils.io.ByteReadChannel = channel
                        })
                    }
                }
            }
            try {
                delay(200)
                val response = withTimeout(2000) { client.get("/api/lists/changes") { bearerAuth(account.bearer) } }
                assertThat(response.status.value).isEqualTo(200)
            } finally { held.forEach { it.cancel(null) }; senders.forEach { it.cancelAndJoin() } }
        }
    }
    @Test fun aServerOnHttpsTellsBrowsersToKeepUsingItAndALocalOneDoesNot() {
        for ((web, expected) in listOf(f.web to "max-age=31536000", WebIdentity(WebIdentityConfig("http://localhost:8080", null, true), db, f.auth) to null)) testApplication {
            application { relayModule(f.relay, webIdentity = web) }
            for (path in listOf("/", "/auth/config", "/api/me")) assertThat(client.get(path).headers["Strict-Transport-Security"]).isEqualTo(expected)
        }
    }
    @Test fun operatorMetricsArePrivateAggregateAndReportErrorsWithoutRoutingLabels() = testApplication {
        val operations = RelayMetrics(db)
        val account = f.account("Synthetic")
        application { relayModule(f.relay, operations, webIdentity = f.web) }
        assertThat(client.get("/metrics").status.value).isEqualTo(404)
        assertThat(client.get("/api/lists/changes").status.value).isEqualTo(401)
        assertThat(client.get("/readyz").status.value).isEqualTo(200)
        val monitor = operations.listen("127.0.0.1", 0)
        try {
            val connection = java.net.URI("http://127.0.0.1:${monitor.address.port}/metrics").toURL().openConnection() as java.net.HttpURLConnection
            val metrics = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            assertThat(metrics).contains("usuals_requests_total 1")
            assertThat(metrics).contains("usuals_request_client_errors_total 1")
            assertThat(metrics).contains("usuals_requests_active 0")
            assertThat(metrics).contains("usuals_requests_waiting 0")
            assertThat(metrics).contains("usuals_storage_probe_ok 1")
            assertThat(metrics).contains("usuals_invitation_mail_queued 0")
            assertThat(metrics).containsMatch("usuals_heap_used_bytes [1-9]")
            assertThat(metrics).contains("usuals_jdbc_connections{state=\"active\"} 0")
            assertThat(metrics).contains("usuals_jdbc_waiting 0")
            db.source.connection.use { assertThat(operations.render()).contains("usuals_jdbc_connections{state=\"active\"} 1") }
            assertThat(metrics).doesNotContain(account.id); assertThat(metrics).doesNotContain(account.bearer)
        } finally { monitor.stop(0) }
    }
    @Test fun missingRestoreMetadataCannotAdoptExistingRowsAndMigrationChecksumIsEnforced() {
        f.account("Synthetic")
        db.transaction { it.execute("DELETE FROM relay_meta") }
        assertThrows(IllegalStateException::class.java) { db.fence(identity.serverId, uuid()) }
        assertThat(db.transaction { c -> c.query("SELECT count(*) FROM relay_meta") { it.getLong(1) }.single() }).isEqualTo(0)
        db.migrate()
        db.transaction { it.execute("UPDATE schema_migration SET checksum='modified'") }
        assertThrows(IllegalStateException::class.java) { db.migrate() }
    }
    @Test fun maintenanceOutlastsTheRequestStatementLimit() {
        assertThrows(java.sql.SQLException::class.java) { db.transaction { c -> c.query("SELECT pg_sleep(6)") { Unit } } }
        db.maintenance { c -> c.query("SELECT pg_sleep(6)") { Unit } }
    }

    /** Forwards to the test database until [silent], then keeps the connections open and passes nothing on. */
    private class Proxy(private val host: String, private val port: Int) : AutoCloseable {
        @Volatile var silent = false
        private val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress())
        private val sockets = java.util.concurrent.ConcurrentLinkedQueue<java.io.Closeable>()
        val address = "127.0.0.1:${server.localPort}"
        init { kotlin.concurrent.thread(isDaemon = true) { runCatching { while (true) {
            val near = server.accept(); val far = java.net.Socket(host, port)
            sockets += near; sockets += far; pipe(near, far); pipe(far, near)
        } } } }
        private fun pipe(from: java.net.Socket, to: java.net.Socket) = kotlin.concurrent.thread(isDaemon = true) { runCatching {
            val buffer = ByteArray(8192)
            while (true) { val read = from.getInputStream().read(buffer); if (read < 0) break; if (!silent) to.getOutputStream().write(buffer, 0, read) }
        } }
        override fun close() { (sockets + server).forEach { runCatching { it.close() } } }
    }

    @Test fun aDatabaseThatFallsSilentReleasesTheThreadAndIsFoundAgain() {
        val url = checkNotNull(System.getenv("USUALS_TEST_JDBC_URL"))
        val target = java.net.URI(url.removePrefix("jdbc:"))
        Proxy(target.host, target.port).use { proxy ->
            Database.pool(url.replace(target.authority, proxy.address), System.getenv("USUALS_TEST_DB_USER"), System.getenv("USUALS_TEST_DB_PASSWORD")).use { pool ->
                val behind = Database(pool)
                assertThat(behind.ready()).isTrue()
                val started = System.nanoTime()
                assertThrows(java.sql.SQLException::class.java) {
                    behind.transaction { c -> proxy.silent = true; c.query("SELECT 1") { Unit } }
                }
                assertThat((System.nanoTime() - started) / 1_000_000_000).isLessThan(30)
                proxy.silent = false
                assertThat((1..10).any { behind.ready() || run { Thread.sleep(500); false } }).isTrue()
            }
        }
    }

    @Test fun httpBoundsAndStrictParsing() = testApplication {
        val account = f.account("Synthetic")
        application { relayModule(f.relay, webIdentity = f.web) }
        assertThat(client.get("/healthz").status).isEqualTo(HttpStatusCode.OK)
        assertThat(client.get("/readyz").status).isEqualTo(HttpStatusCode.OK)
        suspend fun put(body: String) = client.put("/api/lists/${uuid()}") { bearerAuth(account.bearer); contentType(ContentType.Application.Json); setBody(body) }
        assertThat(put("""{"projection":{"name":"a","name":"b"}}""").status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(put("""{"projection":{"name":"a"},"extra":1}""").status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(put(" ".repeat(8 * 1024 * 1024 + 1)).status).isEqualTo(HttpStatusCode.PayloadTooLarge)
        val compressed = client.put("/api/lists/${uuid()}") { bearerAuth(account.bearer); contentType(ContentType.Application.Json); header(HttpHeaders.ContentEncoding, "gzip"); setBody("{}") }
        assertThat(compressed.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(put("""{"projection":{"name":"a"}}""").status).isEqualTo(HttpStatusCode.Created)
    }
}
