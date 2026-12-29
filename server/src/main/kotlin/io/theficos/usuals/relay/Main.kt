package io.theficos.usuals.relay

import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.netty.Netty
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.system.exitProcess

private val commands = linkedMapOf(
    "init-identity" to 0, "migrate" to 0, "restore-fence" to 0, "local-admin" to 2, "local-reset" to 2, "list-rewrap" to 2, "ai-rewrap" to 2)
/** What to print instead of running, or null when [args] name a command with all its arguments, or none to start the server. */
internal fun usage(args: Array<String>): String? = if (args.isEmpty() || commands[args[0]] == args.size - 1) null else """
    Usage: usuals-relay [command]
    Without a command it starts the server. Commands:
      init-identity                            create the server identity and restore fence
      migrate                                  update the database schema
      restore-fence                            sign everyone out after restoring a backup
      local-admin USERNAME SETUP_FILE          create an administrator
      local-reset USERNAME SETUP_FILE          reset a local account's password
      list-rewrap OLD_KEY_FILE NEW_KEY_FILE    re-encrypt the stored lists
      ai-rewrap OLD_KEY_FILE NEW_KEY_FILE      re-encrypt the personal AI keys
""".trimIndent()

fun main(args: Array<String>) {
    usage(args)?.let { System.err.println(it); exitProcess(2) }
    // A listener or worker that is already running would keep a failed process alive without serving anything.
    try { launch(args) } catch (error: Throwable) { error.printStackTrace(); exitProcess(1) }
}
private fun launch(args: Array<String>) {
    val command = args.firstOrNull()
    fun done(result: String) = println("$command: $result")
    val identityPath = Path.of(required("USUALS_IDENTITY_FILE"))
    val fencePath = Path.of(required("USUALS_FENCE_FILE"))
    if (command == "init-identity") {
        Identity.create(identityPath)
        Files.createFile(fencePath, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")))
        java.nio.channels.FileChannel.open(fencePath, java.nio.file.StandardOpenOption.WRITE).use { channel ->
            val bytes = java.nio.ByteBuffer.wrap(UUID.randomUUID().toString().toByteArray())
            while (bytes.hasRemaining()) channel.write(bytes)
            channel.force(true)
        }
        java.nio.channels.FileChannel.open(fencePath.toAbsolutePath().parent, java.nio.file.StandardOpenOption.READ).use { it.force(true) }
        return done("identity and fence created")
    }
    val identity = setting("USUALS_IDENTITY_FILE") { Identity.load(identityPath) }
    val fence = if (command == "restore-fence") null else setting("USUALS_FENCE_FILE") { Files.readString(fencePath).trim().also { UUID.fromString(it) } }
    val environment = System.getenv()
    val local = environment["USUALS_LOCAL_ONLY"] == "true"
    val origin = required("USUALS_ORIGIN").let { setting("USUALS_ORIGIN") { canonicalOrigin(it, local) } }
    val password = required("USUALS_DB_PASSWORD_FILE").let { setting("USUALS_DB_PASSWORD_FILE") { Files.readString(Path.of(it)).trim() } }
    Database.pool(required("USUALS_JDBC_URL"), required("USUALS_DB_USER"), password, maintenance = command != null).use { pool ->
        val db = Database(pool)
        if (command == "migrate") return done(db.migrate().let { if (it == 0) "up to date" else "$it applied" })
        if (command == "restore-fence") { RestoreFence.apply(db, identity.serverId, fencePath); return done("fence replaced") }
        db.checkSchema()
        db.fence(identity.serverId, requireNotNull(fence))
        if (command == "ai-rewrap") {
            val count = AiGateway(db, AiConfiguration(wrappingKey = AiConfiguration.readKey(Path.of(args[1])))).rewrap(AiConfiguration.readKey(Path.of(args[2])))
            return done("$count keys re-encrypted")
        }
        if (command == "list-rewrap") {
            val count = ListCipher(AiConfiguration.readKey(Path.of(args[1]))).rewrap(db, ListCipher(AiConfiguration.readKey(Path.of(args[2]))))
            return done("$count lists re-encrypted")
        }
        val identityConfig = WebIdentityConfig.fromEnvironment(origin)
        val auth = Auth(db)
        if (command != null) {
            WebIdentity.create(requireNotNull(identityConfig) { "local_accounts_disabled" }, db, auth).localOperator(args[1], Path.of(args[2]), command == "local-reset")
            return done("setup file written")
        }
        // Lists are stored encrypted: the server does not start without the key that opens them.
        val cipher = ListCipher.fromEnvironment().also { it.check(db) }
        val relay = Relay(db, identity, auth, cipher)
        val operations = RelayMetrics(db, build = environment["USUALS_BUILD"]); val failures = FailureLog()
        val invitations = MailConfiguration.fromEnvironment(origin)?.let { mail ->
            require(identityConfig?.oidc != null) { "email_invitations_require_oidc" }
            Invitations(relay, identityConfig, SmtpInvitationMailer(mail), mail, operations, failures)
        }
        require(identityConfig?.invitationOnly != true || invitations != null) { "invitation_admission_requires_email" }
        val webIdentity = identityConfig?.let { WebIdentity(it, db, auth, invitations = invitations) }
        val ingress = TrustedIngress.fromEnvironment()
        val browserModels = BrowserModels.fromEnvironment()
        val ai = AiGateway(db, AiConfiguration.fromEnvironment(), accountLimits = identityConfig?.accountLimits ?: AccountLimits())
        val policy = identityConfig?.let { AccountPolicy.fromEnvironment(db, it.accountLimits) }
        val lifecycle = webIdentity?.let { AccountLifecycle.fromEnvironment(relay, it) }
        val operationsPort = number(environment, "USUALS_OPS_PORT", 9090, 0..65535)
        val publicPort = number(environment, "PORT", 8080, 0..65535)
        // Threads start here, after every setting was read.
        val monitor = operations.listen(environment["USUALS_OPS_BIND"] ?: "127.0.0.1", operationsPort)
        Runtime.getRuntime().addShutdownHook(Thread { monitor.stop(0) })
        invitations?.start()
        Runtime.getRuntime().addShutdownHook(Thread { invitations?.close() })
        embeddedServer(Netty, configure = {
            connector { host = if (local) "127.0.0.1" else "0.0.0.0"; port = publicPort }
            connectionGroupSize = 1; workerGroupSize = 2; callGroupSize = 4
        }) { relayModule(relay, operations, ingress, webIdentity, browserModels, ai, policy, lifecycle, failures) }.start(wait = true)
    }
}
private fun required(name: String) = System.getenv(name)?.takeIf(String::isNotBlank) ?: throw IllegalArgumentException("missing_config:$name")
