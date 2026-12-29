package io.theficos.usuals.relay

/** A setting that fails its checks is named; its value is never repeated, and neither is an error that could quote it. */
internal inline fun <T> setting(name: String, read: () -> T): T =
    try { read() } catch (_: Exception) { throw IllegalArgumentException("invalid_config:$name") }
internal fun flag(environment: Map<String, String>, name: String, default: Boolean = false): Boolean =
    setting(name) { environment[name]?.toBooleanStrict() ?: default }
internal fun number(environment: Map<String, String>, name: String, default: Int, range: IntRange): Int =
    setting(name) { (environment[name]?.toInt() ?: default).also { require(it in range) } }
