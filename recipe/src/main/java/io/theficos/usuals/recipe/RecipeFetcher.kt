package io.theficos.usuals.recipe

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.ResponseBody
import okio.ByteString.Companion.decodeHex

enum class RecipeProblem { INVALID_URL, BLOCKED, HTTP, UNREACHABLE, TIMEOUT, TOO_LARGE, NOT_HTML }
sealed interface RecipeFetch {
    data class Read(val url: String, val document: RecipeDocument?, val prose: String, val documents: List<RecipeDocument> = listOfNotNull(document), val proseTruncated: Boolean = false) : RecipeFetch
    data class Failed(val problem: RecipeProblem, val httpCode: Int? = null) : RecipeFetch
}

class RecipeFetcher(
    private val extractor: RecipeJsonLd,
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
    private val userAgent: String = "Usuals",
) {
    suspend fun fetch(url: String): RecipeFetch {
        val address = url.toHttpUrlOrNull() ?: return RecipeFetch.Failed(RecipeProblem.INVALID_URL)
        if (address.username.isNotEmpty() || address.password.isNotEmpty()) return RecipeFetch.Failed(RecipeProblem.INVALID_URL)
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(Request.Builder().url(address).header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml").build())
            // Keep cancellation attached until the body is read and closed, not just until headers arrive.
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resume(failure(e)) }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use(::readResponse) }
                        .recoverCatching { error -> if (error is IOException) failure(error) else throw error }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun readResponse(response: Response): RecipeFetch {
        if (response.code in setOf(401, 403, 429)) return RecipeFetch.Failed(RecipeProblem.BLOCKED, response.code)
        if (!response.isSuccessful) return RecipeFetch.Failed(RecipeProblem.HTTP, response.code)
        val body = response.body ?: return RecipeFetch.Failed(RecipeProblem.NOT_HTML)
        if (body.contentType()?.subtype?.let { it != "html" && it != "xhtml+xml" } == true) return RecipeFetch.Failed(RecipeProblem.NOT_HTML)
        if (body.contentLength() > MAX_BYTES) return RecipeFetch.Failed(RecipeProblem.TOO_LARGE)
        val source = body.source()
        source.request(MAX_BYTES + 1)
        if (source.buffer.size > MAX_BYTES) return RecipeFetch.Failed(RecipeProblem.TOO_LARGE)
        val html = source.readString(charsetOf(body)).removePrefix("\uFEFF")
        val documents = extractor.extractAll(html)
        val document = documents.firstOrNull()
        val prose = if (document == null) HtmlText.prose(html) else ""
        if (document == null && isChallenge(html, prose)) return RecipeFetch.Failed(RecipeProblem.BLOCKED, response.code)
        val limit = MarkdownIngredients.MAX_TEXT
        return RecipeFetch.Read(response.request.url.toString(), document, prose.take(limit), documents, prose.length > limit)
    }

    /** Many blogs load a captcha for their comment form, so the word alone counts only on a page with almost no text. */
    private fun isChallenge(html: String, prose: String) = CHALLENGE.containsMatchIn(html) ||
        (prose.length < CHALLENGE_TEXT && html.contains("captcha", ignoreCase = true))

    /** Older sites name their encoding only in the page: a byte order mark first, then a meta tag near the start. */
    private fun charsetOf(body: ResponseBody): Charset {
        body.contentType()?.charset()?.let { return it }
        val buffer = body.source().buffer
        val start = buffer.snapshot(minOf(buffer.size, 1024).toInt())
        MARKS.firstOrNull { (mark, _) -> start.startsWith(mark) }?.let { return it.second }
        val name = META_CHARSET.find(start.string(Charsets.ISO_8859_1))?.groupValues?.get(1) ?: return Charsets.UTF_8
        val charset = runCatching { Charset.forName(name) }.getOrNull() ?: return Charsets.UTF_8
        return when {
            // Browsers read both labels this way: the tag was readable as ASCII, and Latin-1 pages use Windows quotes.
            charset.name().startsWith("UTF-16") -> Charsets.UTF_8
            charset == Charsets.ISO_8859_1 -> runCatching { Charset.forName("windows-1252") }.getOrDefault(charset)
            else -> charset
        }
    }

    // The limit for the whole call ends in the parent class, not in SocketTimeoutException.
    private fun failure(error: IOException) = RecipeFetch.Failed(
        if (error is InterruptedIOException) RecipeProblem.TIMEOUT else RecipeProblem.UNREACHABLE,
    )

    private companion object {
        const val MAX_BYTES = 4L * 1024 * 1024
        const val CHALLENGE_TEXT = 500
        val CHALLENGE = Regex("cf-chl-|verify you are human", RegexOption.IGNORE_CASE)
        val META_CHARSET = Regex("""<meta\b[^>]*?\bcharset\s*=\s*["']?\s*([A-Za-z0-9._:-]+)""", RegexOption.IGNORE_CASE)
        val MARKS = listOf("efbbbf".decodeHex() to Charsets.UTF_8, "feff".decodeHex() to Charsets.UTF_16BE, "fffe".decodeHex() to Charsets.UTF_16LE)
    }
}
