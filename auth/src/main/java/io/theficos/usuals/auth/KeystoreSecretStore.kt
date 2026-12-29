package io.theficos.usuals.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.IOException
import java.security.KeyStore

/**
 * The real [SecretStore]: the model API key at rest under a hardware-backed
 * key, the way quire stores calibre-web credentials.
 *
 * [EncryptedSharedPreferences] encrypts both the preference names and their
 * values with a [MasterKey] that lives in the Android Keystore, so the file on
 * disk is opaque and the key material that decrypts it never enters the app's
 * address space in a form a heap dump would give up. The alternative, a plain
 * `SharedPreferences` XML file, is readable by anything with root or an adb
 * backup, and "the key never leaves the device" is a much weaker claim when the
 * device is unlocked and shared.
 *
 * Writes use `commit()` rather than `apply()`. Storing a key is a user action
 * with a visible result ("your key is saved"), and reporting success before the
 * write has landed is how a settings screen ends up lying after a crash. It
 * happens on a settings screen, not in a loop, so the synchronous cost is not
 * worth optimising away. A write that did not land throws, for the same reason:
 * someone told that a key was deleted may hand over a phone that still holds it.
 *
 * Note what is missing: no `TAG`-prefixed log line anywhere in this class
 * interpolates the key, and neither does the failure path. Invariant 5.
 */
class KeystoreSecretStore internal constructor(
    context: Context,
    private val open: (Context) -> SharedPreferences,
) : SecretStore {

    constructor(context: Context) : this(context, ::openEncrypted)

    // The application context, so a store built from an Activity does not pin
    // that Activity for the lifetime of the process.
    private val appContext = context.applicationContext

    /**
     * Guards every mutation. Two callers racing a save against a clear can
     * otherwise interleave their editor transactions and leave the store
     * holding whichever half committed last, which for a secret is the worst
     * kind of surprise: a key that appears to be gone and is not.
     */
    private val mutationLock = Any()

    private var opened: SharedPreferences? = null

    /** Opened on first use, and only a success is kept, so [clear] still works on a file that cannot be read. */
    private fun prefs(): SharedPreferences = synchronized(mutationLock) {
        opened ?: open(appContext).also { opened = it }
    }

    override fun putModelKey(key: String) {
        val cleaned = SecretStore.cleanModelKey(key)
        synchronized(mutationLock) {
            if (!prefs().edit().putString(KEY_MODEL_KEY, cleaned).commit()) throw IOException("the model key was not stored")
        }
    }

    override fun modelKey(): String? =
        prefs().getString(KEY_MODEL_KEY, null)?.takeIf { it.isNotEmpty() }

    override fun clear() {
        synchronized(mutationLock) {
            val committed = try {
                prefs().edit().clear().commit()
            } catch (_: Exception) {
                // The keyset is lost or damaged, so nothing in the file can ever be read again. Removing it with its
                // master key is what lets the next save start over. A read never does this: it may fail only for now.
                deleteUnreadable()
            }
            if (!committed) throw IOException("the model key may still be stored")
        }
    }

    private fun deleteUnreadable(): Boolean {
        opened = null
        if (!appContext.deleteSharedPreferences(FILE_NAME)) return false
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
        return true
    }

    /**
     * Constant by construction. This is the line that makes invariant 5 hold
     * through every accidental string interpolation of a store instance, and
     * [io.theficos.usuals.auth.SecretStoreRedactionTest] fails if it ever
     * starts depending on what is stored.
     */
    override fun toString(): String = "KeystoreSecretStore(model key: ${SecretStore.REDACTED})"

    internal companion object {
        /**
         * Deliberately its own file, separate from [ProviderSettingsStore]'s.
         * The split is the point: see [ProviderSettings].
         */
        internal const val FILE_NAME = "usuals_secrets"

        internal const val KEY_MODEL_KEY = "model_api_key"

        private fun openEncrypted(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
}
