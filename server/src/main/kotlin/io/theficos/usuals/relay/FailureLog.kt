package io.theficos.usuals.relay

import java.io.IOException
import java.sql.SQLException

/**
 * One line per unexpected failure, so an operator can tell a database outage from a fault in the code. It holds the
 * exception's type, its SQLState and our own first frame, never the message, the request or a value from it.
 */
class FailureLog(private val clock: () -> Long = System::nanoTime, private val write: (String) -> Unit = System.err::println) {
    private class Minute(val started: Long) { var lines = 0 }
    // Bounded by the number of places in the code that can fail.
    private val minutes = HashMap<String, Minute>()
    @Synchronized fun record(error: Throwable) {
        // An IOException here is a client that went away; database and provider connections report their own types.
        if (error is RelayError || error is IOException || error !is SQLException && classifyFailure(error).status != 503) return
        val own = error.stackTrace.filter { it.className.startsWith("io.theficos.usuals.") }
        // Database.kt only passes statements on. Its caller tells which one failed.
        val frame = (own.firstOrNull { it.fileName != "Database.kt" } ?: own.firstOrNull())?.let { "${it.fileName}:${it.lineNumber}" } ?: "unknown"
        val minute = minutes[frame]?.takeIf { clock() - it.started < 60_000_000_000 } ?: Minute(clock()).also { minutes[frame] = it }
        if (minute.lines++ >= 3) return
        val state = generateSequence(error) { it.cause }.take(8).filterIsInstance<SQLException>().firstNotNullOfOrNull { it.sqlState }
        write("usuals_failure ${error.javaClass.name}${state?.let { " sqlstate=$it" } ?: ""} at $frame")
    }
}
