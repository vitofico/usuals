package io.theficos.usuals.relay

import kotlinx.serialization.Serializable

class RelayError(val code: String, val status: Int) : RuntimeException(code) {
    fun response() = ErrorResponse(code)
}
internal fun reject(code: String = "invalid", status: Int = 400): Nothing = throw RelayError(code, status)
internal fun expect(condition: Boolean, code: String = "invalid", status: Int = 400) { if (!condition) reject(code, status) }
/** Phones refuse any further field here and then lose the code, so extra detail belongs in a header. */
@Serializable data class ErrorResponse(val code: String)

/** One redacted classification for the wire response and request accounting. */
internal fun classifyFailure(error: Throwable): RelayError = when (error) {
    is kotlinx.coroutines.CancellationException -> throw error
    is RelayError -> error
    is io.theficos.usuals.sync.WireTooLarge -> RelayError("too_large", 413)
    is IllegalArgumentException, is java.nio.BufferUnderflowException -> RelayError("invalid", 400)
    is java.sql.SQLException -> if (error.sqlState?.startsWith("23") == true) RelayError("invalid", 400) else RelayError("unavailable", 503)
    else -> RelayError("unavailable", 503)
}
