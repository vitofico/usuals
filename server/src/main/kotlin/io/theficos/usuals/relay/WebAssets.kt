package io.theficos.usuals.relay

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.theficos.usuals.sync.Wire
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Only packaged browser assets are public. Never fall back to HTML for API paths. */
internal fun Route.webAssets(models: BrowserModels = BrowserModels()) {
    get("/") { call.browserAsset("index.html", models) }
    get("/connect") { call.browserAsset("index.html", models) }
    get("/join") { call.browserAsset("index.html", models) }
    get("/api/locale-inventory") { call.browserAsset("locale-inventory.json", models) }
    get("/locales.json") { call.browserAsset("locales.json", models) }
    get("/model-origins.json") {
        call.response.headers.append(HttpHeaders.CacheControl, "no-store")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondText(models.json(), ContentType.Application.Json)
    }
    for (prefix in listOf("assets", "src", "locales")) {
        get("/$prefix/{path...}") {
            val parts = call.parameters.getAll("path").orEmpty()
            if (parts.isEmpty() || parts.any { !Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}").matches(it) }) {
                call.respond(HttpStatusCode.NotFound)
            } else call.browserAsset("$prefix/" + parts.joinToString("/"), models)
        }
    }
}

private suspend fun ApplicationCall.browserAsset(path: String, models: BrowserModels) {
    val type = when (path.substringAfterLast('.')) {
        "html" -> ContentType.Text.Html
        "mjs" -> ContentType.parse("text/javascript")
        "css" -> ContentType.Text.CSS
        "json" -> ContentType.Application.Json
        "svg" -> ContentType.parse("image/svg+xml")
        "ttf" -> ContentType.parse("font/ttf")
        "txt" -> ContentType.Text.Plain
        else -> null
    }
    val asset = if (type == null) null else BrowserAssetCache.read(path)
    if (asset == null) { respond(HttpStatusCode.NotFound); return }
    val connections = (listOf("'self'") + models.origins).joinToString(" ")
    response.headers.append("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; media-src 'self' blob:; font-src 'self'; connect-src $connections; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; object-src 'none'")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("X-Frame-Options", "DENY")
    response.headers.append("Cross-Origin-Resource-Policy", "same-origin")
    response.headers.append("Cross-Origin-Opener-Policy", "same-origin")
    response.headers.append("Permissions-Policy", "camera=(self), microphone=(), geolocation=(), payment=()")
    if (asset.tag == null) {
        response.headers.append(HttpHeaders.CacheControl, "no-store")
    } else {
        response.headers.append(HttpHeaders.CacheControl, "private, no-cache")
        response.headers.append(HttpHeaders.ETag, asset.tag)
        if (request.headers[HttpHeaders.IfNoneMatch]?.split(',')?.any {
                it.trim() == asset.tag || it.trim() == "*"
            } == true) {
            respond(HttpStatusCode.NotModified)
            return
        }
    }
    response.headers.append(HttpHeaders.Vary, HttpHeaders.AcceptEncoding)
    val gzip = asset.gzip.takeIf { request.acceptEncodingItems().any { it.value == "gzip" && it.quality > 0 } }
    if (gzip != null) response.headers.append(HttpHeaders.ContentEncoding, "gzip")
    respondBytes(gzip ?: asset.bytes, requireNotNull(type))
}

// Concurrent requests share the finite packaged bytes, compressed once, instead of allocating a font per request.
private object BrowserAssetCache {
    class Asset(val bytes: ByteArray, val gzip: ByteArray, val tag: String?)
    private val files = mutableMapOf<String, Asset>()
    @Synchronized fun read(path: String): Asset? {
        files[path]?.let { return it }
        val stream = javaClass.getResourceAsStream("/web/$path") ?: return null
        val bytes = stream.use { it.readNBytes(2 * 1024 * 1024 + 1) }
        if (bytes.size > 2 * 1024 * 1024) return null
        // Browsers revalidate every file, so an upgrade never mixes modules. The page itself carries the content
        // security policy and is always read again. The tag is weak because both encodings share it.
        val tag = if (path == "index.html") null else "W/\"${Wire.hash(bytes)}\""
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        return Asset(bytes, gzip, tag).also { files[path] = it }
    }
}
