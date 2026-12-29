package io.theficos.usuals.auth

/**
 * The one place a secret lives on this device.
 *
 * Usuals holds exactly one secret today: the API key for whichever model
 * provider the user configured. Invariant 5 governs it, and it has two halves.
 * "Never leaves the device" is settled by architecture, since the app talks to
 * the provider directly and there is no proxy to leak through. "Never enters a
 * log" is the half that gets broken by accident, months later, by a debug line
 * someone adds while chasing something else. So this interface is shaped to
 * make that accident awkward:
 *
 * - The key is behind a function, not a property. It never sits in a data class
 *   whose generated `toString()` a future `Log.d("state=$settings")` would
 *   expand.
 * - Every implementation's `toString()` is a constant that names the class and
 *   says nothing else. `SecretStoreRedactionTest` fails when one is not.
 * - [hasModelKey] exists so that "is a provider configured?" never has to pull
 *   the plaintext out to answer. Fewer call sites holding the key is fewer call
 *   sites that can print it.
 *
 * There is no flow or observer here on purpose. The settings screen wants to
 * know whether a key exists, which [hasModelKey] answers on demand, and the
 * agent wants the key itself at the moment it makes a call. Neither needs the
 * value cached in memory between those moments.
 */
interface SecretStore {

    /**
     * Store [key], replacing whatever was there.
     *
     * Spaces, line breaks and invisible characters are removed, because a key
     * is nearly always pasted and none of them can be seen in a password field.
     * A blank key, or one with a character no header can carry, throws
     * [UnusableModelKeyException] and nothing is written.
     */
    fun putModelKey(key: String)

    /** The stored key, or null when no provider key is configured. */
    fun modelKey(): String?

    /** Forget the key. Backs "remove provider" and a factory reset. */
    fun clear()

    /** Whether a key is configured; the rest of the list needs no provider key. */
    fun hasModelKey(): Boolean = modelKey() != null

    companion object {
        /**
         * What a secret looks like anywhere one would otherwise be printed.
         *
         * Kept in one place so a `toString()`, a log formatter and an error
         * mapper all spell redaction the same way, which turns "did we redact
         * this?" into a grep rather than a reading exercise.
         */
        const val REDACTED: String = "[redacted]"

        internal fun cleanModelKey(raw: String): String {
            val key = raw.filterNot { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }
            if (key.isEmpty() || key.any { it !in '!'..'~' }) throw UnusableModelKeyException()
            return key
        }
    }
}

/** The text cannot be a key: it is blank, or it holds a character an HTTP header cannot carry. */
class UnusableModelKeyException : IllegalArgumentException("model key is blank or not plain ASCII")
