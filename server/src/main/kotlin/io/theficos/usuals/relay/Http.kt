package io.theficos.usuals.relay

import io.ktor.http.*
import io.ktor.utils.io.*
import io.ktor.server.application.*
import io.ktor.server.http.HttpRequestLifecycle
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.plugins.compression.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.util.AttributeKey
import io.theficos.usuals.sync.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.ByteArrayOutputStream

/** Time a request spent waiting for a list change, left out of its measured duration. */
private val idle = AttributeKey<Long>("idle")

@OptIn(ExperimentalCoroutinesApi::class)
fun Application.relayModule(relay: Relay, operations: RelayMetrics = RelayMetrics(relay.db), ingress: TrustedIngress = TrustedIngress(), webIdentity: WebIdentity? = null,
    browserModels: BrowserModels = BrowserModels(), ai: AiGateway = AiGateway(relay.db, AiConfiguration()), accountPolicy: AccountPolicy? = null, accountLifecycle: AccountLifecycle? = null,
    failures: FailureLog = FailureLog(), requestMillis: Long = 15000) {
    val connections = webIdentity?.let { Connections(relay.db, relay, it) }
    val lifecycle = accountLifecycle ?: webIdentity?.let { AccountLifecycle(relay, it, null) }
    val aiSlots = Semaphore(2)
    val aiIo = Dispatchers.IO.limitedParallelism(2)
    /** A phone's bearer or a browser's cookie; browser mutations also need the CSRF token. */
    fun ApplicationCall.accountAccess(mutation: Boolean = true): AccountAccess {
        if (request.headers[HttpHeaders.Authorization] != null) {
            val token = bearer(); val binding = requireNotNull(connections)
            val user = relay.db.transaction { binding.caller(it, token) }
            return AccountAccess(user) { c -> expect(binding.caller(c, token) == user, "unauthenticated", 401) }
        }
        val web = webIdentity ?: reject("unauthenticated", 401)
        val caller = if (mutation) webCaller(web) else reader(web)
        return AccountAccess(caller.user.id) { c -> web.current(c, caller) }
    }
    val io = Dispatchers.IO.limitedParallelism(4)
    val identityIo = Dispatchers.IO.limitedParallelism(1)
    val requests = Semaphore(8)
    val identityRequests = Semaphore(1)
    // A stored list is up to 7 MB encoded and several times that decoded, so at most two requests hold one.
    val listWork = Semaphore(2)
    // An upload is up to 8 MB. Its sender may be slow, so it is read under this and not in a request slot.
    val uploads = Semaphore(4)
    // Database work does not stop at a time limit. Its late answer would begin and then break off, and hide the 503.
    sendPipeline.intercept(ApplicationSendPipeline.Before) { currentCoroutineContext().ensureActive() }
    install(StatusPages) {
        exception<Throwable> { call, error ->
            val classified = classifyFailure(error)
            failures.record(error)
            if (classified.status == 429) call.response.headers.append(HttpHeaders.RetryAfter, "60")
            call.respondText(Wire.json.encodeToString(ErrorResponse.serializer(), classified.response()), ContentType.Application.Json,
                HttpStatusCode.fromValue(classified.status))
        }
    }
    /** One of the request slots, taken at once or within [wait] ms, the 15 s limit and the database dispatcher. */
    suspend fun <T> admit(identity: Boolean = false, wait: Long = 0, block: suspend () -> T): T {
        val admission = if (identity) identityRequests else requests
        var admitted = admission.tryAcquire()
        try {
            if (!admitted && wait > 0) withTimeoutOrNull(wait) { admission.acquire(); admitted = true }
            expect(admitted, "unavailable", 503)
            return within(requestMillis) { withContext(if (identity) identityIo else io) { block() } }
        } finally { if (admitted) admission.release() }
    }
    suspend fun RoutingContext.run(identity: Boolean = false, admitted: Boolean = true, family: OperationFamily = OperationFamily.OTHER, block: suspend RoutingContext.() -> Unit) {
        val started = System.nanoTime(); var status = 200
        operations.active.incrementAndGet()
        try {
            if (admitted) admit(identity) { block() } else block()
            status = call.response.status()?.value ?: 200
        } catch (error: Throwable) {
            // A cancelled call is a client that left: neither its error nor ours.
            status = if (error is kotlinx.coroutines.CancellationException) 0 else classifyFailure(error).status
            throw error
        } finally {
            operations.active.decrementAndGet(); operations.finished(status, System.nanoTime() - started - (call.attributes.getOrNull(idle) ?: 0), if (identity) OperationFamily.IDENTITY else family)
        }
    }
    /** Reads a small body before a slot is taken, so a slow sender holds none. */
    suspend fun RoutingContext.runWithBody(max: Int, identity: Boolean = false, block: suspend RoutingContext.(ByteArray) -> Unit) = run(identity, admitted = false) {
        call.privateResponse()
        val body = call.smallBody(max)
        admit(identity) { block(body) }
    }
    /** Checks the account, then reads the upload without a request slot. At most four uploads are in memory at a time. */
    suspend fun RoutingContext.upload(max: Int, block: suspend RoutingContext.(AccountAccess, String, ByteArray) -> Unit) = run(admitted = false, family = OperationFamily.LIST_WRITE) {
        call.privateResponse()
        val list = call.routeId("id"); val access = admit { call.accountAccess() }
        var reading = false
        try {
            val body = within(requestMillis) { uploads.acquire(); reading = true; call.bytes(max) }
            admit(wait = 8000) { block(access, list, body) }
        } finally { if (reading) uploads.release() }
    }
    /** Sign-in through a provider is a page navigation: a failure returns to the app, which explains it, instead of showing raw JSON. */
    suspend fun RoutingContext.signInPage(block: suspend RoutingContext.() -> Unit) {
        call.privateResponse()
        try { run(identity = true, block = block) } catch (error: Exception) {
            val code = classifyFailure(error).code
            failures.record(error)
            call.respondRedirect("/?signin=" + if (code in signInProblems) code else if (code == "unauthenticated") "expired" else "unavailable")
        }
    }
    /** Builds and encodes a list response under [listWork]; the bytes are written after it is released. */
    suspend fun <T> ApplicationCall.listed(serializer: KSerializer<T>, status: () -> HttpStatusCode = { HttpStatusCode.OK }, block: suspend () -> T) {
        val queued = System.nanoTime()
        val bytes = listWork.withPermit {
            operations.queueWait(System.nanoTime() - queued)
            Wire.json.encodeToString(serializer, block()).toByteArray()
        }
        operations.payload(bytes.size)
        respondBytes(bytes, ContentType.Application.Json, status())
    }
    // Only this host: the operator's other subdomains are not this server's to decide about.
    if (webIdentity?.config?.secureCookies == true) intercept(ApplicationCallPipeline.Plugins) {
        call.response.headers.append(HttpHeaders.StrictTransportSecurity, "max-age=31536000")
    }
    routing {
        webAssets(browserModels)
        get("/healthz") { call.respondText("ok") }
        // Outside the request slots and metrics: busy requests must not take the only server out of service.
        val probe = Mutex(); var ready = false; var probed: Long? = null
        get("/readyz") {
            val ok = probe.withLock {
                if (probed.let { it == null || System.nanoTime() - it > 2_000_000_000 }) {
                    ready = withContext(Dispatchers.IO) { relay.db.ready() }; probed = System.nanoTime()
                }
                ready
            }
            call.respondText(if (ok) "ok" else "unavailable", status = if (ok) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable)
        }
        get("/v1/server-info") { call.json(relay.identity.info()) }
        if (accountPolicy != null) put("/api/service/accounts/{id}/limits") { runWithBody(1024) { body ->
            expect(call.request.headers.getAll(HttpHeaders.Authorization)?.size == 1 && call.request.headers[HttpHeaders.Cookie] == null, "unauthenticated", 401)
            accountPolicy.authenticate(call.request.headers[HttpHeaders.Authorization])
            call.json(accountPolicy.put(call.routeId("id"), decode(body, 1024)))
        } }
        if (lifecycle?.serviceEnabled == true) route("/api/service/accounts/{id}/closure/{requestId}") {
            fun ApplicationCall.lifecycleAuth() {
                expect(request.headers.getAll(HttpHeaders.Authorization)?.size == 1 && request.headers[HttpHeaders.Cookie] == null, "unauthenticated", 401)
                lifecycle.authenticate(request.headers[HttpHeaders.Authorization])
            }
            get { run { call.privateResponse(); call.lifecycleAuth(); call.json(lifecycle.status(call.routeId("id"), call.routeId("requestId"))) } }
            post { run { call.privateResponse(); call.lifecycleAuth(); call.json(lifecycle.close(call.routeId("id"), call.routeId("requestId"))) } }
            post("purge") { run { call.privateResponse(); call.lifecycleAuth(); call.json(lifecycle.purgeIdentity(call.routeId("id"), call.routeId("requestId"))) } }
        }

        get("/v1/instance") { call.privateResponse(); call.json(InstanceInfo(name = "Usuals", server = relay.identity.info(), occasionPacks = true, accounts = webIdentity != null, ai = webIdentity != null && ai.configuration.profiles.isNotEmpty())) }
        get("/v1/capabilities") { call.privateResponse(); call.json(InstanceCapabilities(relay.identity.serverId, historyDeletion = true)) }
        get("/v1/capabilities/2") {
            call.privateResponse()
            call.json(FeatureCatalog(relay.identity.serverId, listOf("historyDeletion", "occasionPacks")))
        }
        if (webIdentity != null && connections != null) {
            post("/v1/connect") { runWithBody(4096) { body -> call.json(connections.start(decode(body, 4096), ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))) } }
            post("/api/connect/offers") { runWithBody(1024) { body -> call.json(connections.offer(call.webCaller(webIdentity), decode(body, 1024))) } }
            get("/api/connect/offers/{id}") { run { call.privateResponse(); call.json(connections.offerView(call.reader(webIdentity), call.routeId("id"))) } }
            get("/api/connect/{id}") { run { call.privateResponse(); call.json(connections.view(call.reader(webIdentity), call.routeId("id"))) } }
            post("/api/connect/{id}/approve") { run { call.privateResponse(); connections.approve(call.webCaller(webIdentity), call.routeId("id")); call.json(ConnectResult(true)) } }
            get("/api/connections") { run { call.privateResponse(); call.json(connections.sessions(call.reader(webIdentity))) } }
            post("/api/connections/{id}/revoke") { run { call.privateResponse(); connections.revoke(call.webCaller(webIdentity), call.routeId("id")); call.json(ConnectResult(false)) } }
            post("/v1/connect/{id}/complete") { runWithBody(2048) { body -> call.json(connections.complete(call.routeId("id"), decode(body, 2048), ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))) } }
            post("/v1/connection/logout") { run { call.privateResponse(); call.json(connections.logout(call.bearer())) } }
            get("/v1/connection/account") { run { call.privateResponse(); call.json(connections.account(call.bearer())) } }
            get("/v1/ai/settings") { run { call.privateResponse(); call.json(ai.settings(call.accountAccess(mutation = false).user)) } }
            post("/v1/ai/settings") { runWithBody(8192) { body -> val access = call.accountAccess(); call.json(ai.select(access.user, decode(body, 8192), access.verify)) } }
            for (action in listOf("probe", "probe-image", "text", "image")) post("/v1/ai/$action") { run(admitted = false, family = OperationFamily.AI) {
                call.privateResponse()
                expect(aiSlots.tryAcquire(), "unavailable", 503)
                try {
                    within(40000) { withContext(aiIo) {
                        val access = call.accountAccess()
                        val max = if (action == "image") 2900000 else 130000
                        val request = within(5000) { decode<AiRequest>(call.bytes(max), max) }
                        val reply = try { ai.execute(access.user, action, request, access.verify) }
                        catch (failure: io.theficos.usuals.llm.ModelCallException) { AiReply(reachable = false, structured = false, problem = failure.problem.kind.name) }
                        if (reply.problem != null) operations.providerFailed()
                        call.json(reply)
                    } }
                } finally { aiSlots.release() }
            } }
            val lists = requireNotNull(lifecycle).lists
            route("/api/account/export") { compressed(); get { run {
                call.privateResponse()
                call.response.headers.append(HttpHeaders.ContentDisposition, "attachment; filename=\"usuals-account.json\"")
                val caller = call.reader(webIdentity)
                call.listed(AccountExport.serializer()) {
                    AccountExport(caller.user, lists.changes(AccountAccess(caller.user.id) { c -> webIdentity.current(c, caller) }, call.request.queryParameters["cursor"], 200))
                }
            } } }
            // Checks a password, so it belongs with the sign-in work.
            post("/api/account/closure-requests") { runWithBody(2048, identity = true) { body ->
                call.json(requireNotNull(lifecycle).authorize(call.webCaller(webIdentity), decode(body, 2048)))
            } }
            route("/api/lists") {
                compressed()
                route("changes") { install(HttpRequestLifecycle) { cancelCallOnClose = true }; get { run(admitted = false, family = OperationFamily.FEED) {
                    call.privateResponse()
                    val cursor = call.request.queryParameters["cursor"]
                    val includeActivity = call.request.queryParameters["activity"] == "1"
                    val limit = (call.request.queryParameters["limit"] ?: "100").toInt()
                    val wait = (call.request.queryParameters["wait"] ?: "0").toInt().also { expect(it in 0..25) }
                    val access = admit { call.accountAccess(mutation = false) }
                    // Registered before the first read, so a change committed in between still wakes this request.
                    val waiter = if (wait > 0) lists.waiters.register(access.user) else null
                    try {
                        suspend fun answer(always: Boolean, wait: Long = 0) = admit(wait = wait) {
                            val queued = System.nanoTime()
                            val bytes = listWork.withPermit {
                                operations.queueWait(System.nanoTime() - queued)
                                lists.changes(access, cursor, limit, includeActivity).takeIf { always || it.reset || it.lists.isNotEmpty() || it.removed.isNotEmpty() }
                                    ?.let { Wire.json.encodeToString(ListPage.serializer(), it).toByteArray() }
                            }
                            bytes?.let { operations.payload(it.size); call.respondBytes(it, ContentType.Application.Json) } != null
                        }
                        // Waiting holds no request slot and runs outside the 15 s limit.
                        if (!answer(waiter == null)) {
                            val started = System.nanoTime()
                            operations.waiting.incrementAndGet()
                            try { withTimeoutOrNull(wait * 1000L) { requireNotNull(waiter).await() } }
                            finally {
                                operations.waiting.decrementAndGet()
                                call.attributes.put(idle, System.nanoTime() - started)
                            }
                            // One change wakes every device of every member at once, so they queue for a slot. The web
                            // app gives up after 35 s: 25 s of waiting, this queue and the read itself fit in that.
                            answer(true, wait = 8000)
                        }
                    } finally { if (waiter != null) lists.waiters.release(access.user, waiter) }
                } } }
                put("{id}") { upload(8 * 1024 * 1024) { access, list, body ->
                    var created = false
                    call.listed(ListView.serializer(), { if (created) HttpStatusCode.Created else HttpStatusCode.OK }) {
                        lists.create(access, list, decode(body, 8 * 1024 * 1024, payload = true)).also { created = it.second }.first
                    }
                } }
                post("{id}/intents") { upload(2 * 1024 * 1024) { access, list, body ->
                    call.listed(BatchView.serializer()) { lists.apply(access, list, decode(body, 2 * 1024 * 1024, payload = true)) }
                } }
                delete("{id}") { run { call.privateResponse(); lists.delete(call.accountAccess(), call.routeId("id")); call.respond(HttpStatusCode.NoContent) } }
                post("{id}/members") { runWithBody(1024) { body ->
                    val access = call.accountAccess(); val list = call.routeId("id"); val request = decode<AddMember>(body, 1024)
                    call.listed(ListView.serializer()) { lists.add(access, list, request) }
                } }
                put("{id}/archived") { runWithBody(1024) { body ->
                    val access = call.accountAccess(); val list = call.routeId("id"); val request = decode<ArchiveList>(body, 1024)
                    call.listed(ListView.serializer()) { lists.archive(access, list, request) }
                } }
                delete("{id}/members/{userId}") { run {
                    call.privateResponse(); lists.remove(call.accountAccess(), call.routeId("id"), call.routeId("userId")); call.respond(HttpStatusCode.NoContent)
                } }
            }
            get("/api/people") { run { call.privateResponse(); call.json(lists.people(call.accountAccess(mutation = false), call.request.queryParameters["q"] ?: "")) } }
            webIdentity.invitations?.let { invitations ->
                get("/api/invitations/challenge") { run {
                    call.privateResponse()
                    val start = invitations.challenge(ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))
                    call.webCookie(webIdentity, webIdentity.invitationCookieName(), start.token, 1800)
                    call.json(start.result)
                } }
                post("/api/invitations/context") { runWithBody(1024) { body ->
                    invitations.attach(call.request.cookies[webIdentity.invitationCookieName()] ?: "", call.request.headers[HttpHeaders.Origin], call.request.headers["X-CSRF-Token"], decode(body, 1024))
                    call.respond(HttpStatusCode.NoContent)
                } }
                get("/api/invitations/current") { run {
                    call.privateResponse()
                    val caller = try { call.reader(webIdentity) } catch (e: RelayError) { if (e.status in setOf(401, 403)) null else throw e }
                    call.json(invitations.preview(call.request.cookies[webIdentity.invitationCookieName()], caller) { c -> caller?.let { webIdentity.current(c, it) } })
                } }
                post("/api/invitations/accept") { run {
                    call.privateResponse(); val caller = call.webCaller(webIdentity)
                    call.listed(InvitationAccepted.serializer()) { invitations.accept(call.request.cookies[webIdentity.invitationCookieName()], caller, lists) { webIdentity.current(it, caller) } }
                } }
                post("/api/invitations/dismiss") { run {
                    call.privateResponse()
                    expect(call.request.headers[HttpHeaders.Origin] == webIdentity.config.origin, "forbidden", 403)
                    call.webCookie(webIdentity, webIdentity.invitationCookieName(), "", 0)
                    call.respond(HttpStatusCode.NoContent)
                } }
                for (admin in listOf(false, true)) route(if (admin) "/api/admin/invitations" else "/api/lists/{id}/invitations") {
                    get { run {
                        call.privateResponse(); val caller = call.reader(webIdentity)
                        call.json(invitations.page(caller, if (admin) null else call.routeId("id")) { webIdentity.current(it, caller) })
                    } }
                    post { runWithBody(1024) { body ->
                        val caller = call.webCaller(webIdentity); val request = decode<SendInvitation>(body, 1024)
                        call.json(invitations.send(caller, if (admin) null else call.routeId("id"), request) { webIdentity.current(it, caller) }, HttpStatusCode.Created)
                    } }
                    post("{invitationId}/resend") { run {
                        call.privateResponse(); val caller = call.webCaller(webIdentity)
                        call.json(invitations.change(caller, if (admin) null else call.routeId("id"), call.routeId("invitationId"), true) { webIdentity.current(it, caller) })
                    } }
                    delete("{invitationId}") { run {
                        call.privateResponse(); val caller = call.webCaller(webIdentity)
                        call.json(invitations.change(caller, if (admin) null else call.routeId("id"), call.routeId("invitationId"), false) { webIdentity.current(it, caller) })
                    } }
                }
            }
        }
        // The household relay is gone; older apps read this and ask their user to update.
        for (path in listOf("/v1/households", "/v1/invites", "/v1/join-requests", "/v1/lists", "/v1/devices", "/v1/changes", "/v1/account/households", "/api/households", "/api/devices/link")) {
            route("$path/{...}") { handle { call.respondText("{\"code\":\"upgrade_required\"}", ContentType.Application.Json, HttpStatusCode.UpgradeRequired) } }
        }

        get("/auth/config") { run { call.privateResponse(); call.json(WebAuthConfig(webIdentity != null, if (webIdentity?.config?.oidc != null) "/auth/login" else null, webIdentity?.config?.oidc != null, webIdentity?.config?.localEnabled == true,
            if (webIdentity?.config?.oidc?.registrationEnabled == true) "/auth/register" else null, webIdentity?.invitations != null, webIdentity?.config?.invitationOnly == true, webIdentity?.config?.directory ?: "all")) } }
        if (webIdentity != null) {
            for (register in listOf(false, true)) get(if (register) "/auth/register" else "/auth/login") { signInPage {
                val start = webIdentity.begin(ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()), register,
                    call.request.queryParameters["fresh"] == "true", call.request.cookies[webIdentity.invitationCookieName()])
                call.webCookie(webIdentity, webIdentity.loginCookieName(), start.browserToken, 300)
                call.respondRedirect(start.location)
            } }
            get("/auth/callback") { signInPage {
                call.webCookie(webIdentity, webIdentity.loginCookieName(), "", 0)
                fun single(name: String) = call.request.queryParameters.getAll(name)?.singleOrNull() ?: reject("unauthenticated", 401)
                if ("iss" in call.request.queryParameters) expect(single("iss") == webIdentity.config.oidc?.issuer, "unauthenticated", 401)
                call.request.queryParameters["error"]?.let { if (it == "access_denied") reject("cancelled", 401) else reject("identity_unavailable", 503) }
                val complete = webIdentity.complete(single("code"), single("state"), call.request.cookies[webIdentity.loginCookieName()] ?: "",
                    ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))
                call.webCookie(webIdentity, webIdentity.sessionCookieName(), complete.token, WebIdentity.SESSION_SECONDS)
                call.respondRedirect("/")
            } }
            get("/api/me") { run { call.privateResponse(); call.json(webIdentity.me(call.reader(webIdentity))) } }
            get("/api/sessions") { run { call.privateResponse(); call.json(webIdentity.sessions(call.webToken(webIdentity))) } }
            post("/auth/logout") { run {
                call.privateResponse(); webIdentity.logout(call.webCaller(webIdentity))
                call.webCookie(webIdentity, webIdentity.sessionCookieName(), "", 0); call.respond(HttpStatusCode.NoContent)
            } }
            post("/auth/switch") { run(identity = true) {
                call.privateResponse()
                val result = webIdentity.switchAccount(call.webCaller(webIdentity))
                call.webCookie(webIdentity, webIdentity.sessionCookieName(), "", 0)
                call.json(result)
            } }
            post("/api/sessions/{id}/revoke") { run {
                call.privateResponse(); webIdentity.revoke(call.webCaller(webIdentity), call.routeId("id")); call.respond(HttpStatusCode.NoContent)
            } }
            get("/api/admin/users") { run { call.privateResponse(); call.json(webIdentity.users(call.webToken(webIdentity), call.request.queryParameters["after"])) } }
            post("/api/admin/users/{id}") { runWithBody(1024) { body ->
                call.json(webIdentity.update(call.webCaller(webIdentity), call.routeId("id"), decode(body, 1024)))
            } }
            post("/api/admin/users/{id}/revoke-sessions") { run {
                call.privateResponse(); webIdentity.revokeUser(call.webCaller(webIdentity), call.routeId("id")); call.respond(HttpStatusCode.NoContent)
            } }
            if (webIdentity.config.localEnabled) {
                get("/auth/local/challenge") { run(identity = true) {
                    call.privateResponse()
                    val challenge = webIdentity.localChallenge(ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))
                    call.webCookie(webIdentity, webIdentity.localCookieName(), challenge.browserToken, 300)
                    call.json(challenge.result)
                } }
                post("/auth/local/login") { run(identity = true) {
                    call.privateResponse(); call.webCookie(webIdentity, webIdentity.localCookieName(), "", 0)
                    val result = webIdentity.localLogin(call.request.cookies[webIdentity.localCookieName()] ?: "", call.request.headers[HttpHeaders.Origin], call.request.headers["X-CSRF-Token"],
                        ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty())) { decode(call.smallBody(2048), 2048) }
                    call.webCookie(webIdentity, webIdentity.sessionCookieName(), result.token, WebIdentity.SESSION_SECONDS); call.respond(HttpStatusCode.NoContent)
                } }
                post("/auth/local/activate") { run(identity = true) {
                    call.privateResponse(); call.webCookie(webIdentity, webIdentity.localCookieName(), "", 0)
                    val result = webIdentity.localActivate(call.request.cookies[webIdentity.localCookieName()] ?: "", call.request.headers[HttpHeaders.Origin], call.request.headers["X-CSRF-Token"],
                        ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty())) { decode(call.smallBody(2048), 2048) }
                    call.webCookie(webIdentity, webIdentity.sessionCookieName(), result.token, WebIdentity.SESSION_SECONDS); call.respond(HttpStatusCode.NoContent)
                } }
                post("/auth/local/password") { runWithBody(2048, identity = true) { body ->
                    webIdentity.localPassword(call.webCaller(webIdentity), decode(body, 2048), ingress.client(call.request.local.remoteHost, call.request.headers.getAll("X-Forwarded-For").orEmpty()))
                    call.webCookie(webIdentity, webIdentity.sessionCookieName(), "", 0); call.respond(HttpStatusCode.NoContent)
                } }
                post("/api/admin/local-users") { runWithBody(1024) { body ->
                    call.json(webIdentity.localCreate(call.webCaller(webIdentity), decode(body, 1024)), HttpStatusCode.Created)
                } }
                post("/api/admin/users/{id}/reset-local-password") { run {
                    call.privateResponse(); call.json(webIdentity.localReset(call.webCaller(webIdentity), call.routeId("id")))
                } }
            }
        }
    }
}
/** The web app has a sentence for each of these; it also knows "expired" and "unavailable". */
private val signInProblems = setOf("cancelled", "forbidden", "invitation_required", "email_verification_required", "reauthentication_required")
/** A limit this server sets is its own failure, not a cancelled call: the client gets the usual JSON error. */
private suspend fun <T> within(millis: Long, block: suspend CoroutineScope.() -> T): T =
    try { withTimeout(millis, block) } catch (_: TimeoutCancellationException) { reject("unavailable", 503) }
private fun Route.compressed() { install(Compression) { mode = CompressionConfig.Mode.CompressResponse; gzip { minimumSize(1024) } } }
private fun WebIdentity.sessionCookieName() = if (config.secureCookies) "__Host-usuals-session" else "usuals-session"
private fun WebIdentity.loginCookieName() = if (config.secureCookies) "__Host-usuals-login" else "usuals-login"
private fun WebIdentity.localCookieName() = if (config.secureCookies) "__Host-usuals-local-login" else "usuals-local-login"
private fun WebIdentity.invitationCookieName() = if (config.secureCookies) "__Host-usuals-invitation" else "usuals-invitation"
private fun ApplicationCall.webToken(identity: WebIdentity) = request.cookies[identity.sessionCookieName()] ?: reject("unauthenticated", 401)
private fun ApplicationCall.webCaller(identity: WebIdentity) = session(identity, identity.csrf(webToken(identity), request.headers[HttpHeaders.Origin], request.headers["X-CSRF-Token"]))
private fun ApplicationCall.reader(identity: WebIdentity) = session(identity, identity.reader(webToken(identity)))
/** The cookie follows the session's sliding expiry, so an active browser stays signed in. */
private fun ApplicationCall.session(identity: WebIdentity, caller: WebCaller) =
    caller.also { if (it.renewed) webCookie(identity, identity.sessionCookieName(), webToken(identity), WebIdentity.SESSION_SECONDS) }
private fun ApplicationCall.webCookie(identity: WebIdentity, name: String, value: String, maxAge: Int) {
    response.cookies.append(Cookie(name, value, path = "/", maxAge = maxAge, secure = identity.config.secureCookies, httpOnly = true, extensions = mapOf("SameSite" to "Lax")))
}
private fun ApplicationCall.privateResponse() {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    response.headers.append("Pragma", "no-cache")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("X-Content-Type-Options", "nosniff")
}
private suspend fun ApplicationCall.smallBody(max: Int): ByteArray = within(3000) { bytes(max) }
/** [payload] admits the JSON nulls and larger objects that list projections and intents carry. */
private inline fun <reified T> decode(bytes: ByteArray, max: Int, payload: Boolean = false): T = Wire.json.decodeFromJsonElement(Wire.strictJson(bytes, max, payload))
private suspend fun ApplicationCall.bytes(max: Int): ByteArray {
    expect(request.headers[HttpHeaders.ContentEncoding].let { it == null || it == "identity" })
    request.headers[HttpHeaders.ContentLength]?.let { expect(it.toLong() in 0..max.toLong(), "too_large", 413) }
    expect(request.contentType().match(ContentType.Application.Json))
    val channel = receiveChannel(); val buffer = ByteArray(8192); val output = ByteArrayOutputStream()
    while (true) {
        // The sender went away in the middle of its body.
        val n = try { channel.readAvailable(buffer, 0, minOf(buffer.size, max - output.size() + 1)) } catch (_: java.io.IOException) { reject() }
        if (n < 0) break
        output.write(buffer, 0, n); expect(output.size() <= max, "too_large", 413)
    }
    return output.toByteArray()
}
private suspend inline fun <reified T> ApplicationCall.json(value: T, status: HttpStatusCode = HttpStatusCode.OK) = respondText(Wire.json.encodeToString(kotlinx.serialization.serializer<T>(), value), ContentType.Application.Json, status)
private fun ApplicationCall.bearer(): String {
    val header = request.headers[HttpHeaders.Authorization] ?: reject("unauthenticated", 401)
    expect(header.startsWith("Bearer ") && header.length == 50, "unauthenticated", 401)
    return header.substring(7)
}
private fun ApplicationCall.routeId(name: String) = parameters[name]?.also { id(it) } ?: reject()
