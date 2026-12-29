package io.theficos.usuals.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.system.Os
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Wrapped private state never enters Room, backups or shopping archives. */
class SyncVault(context: Context, namespace: String = "sync", private val keys: VaultKeys = KeystoreVaultKeys) {
    init { require(namespace.matches(Regex("[a-z0-9-]{1,64}"))) }
    private val alias = if (namespace == "sync") ALIAS else "${ALIAS}_$namespace"
    private val directory = File(context.applicationContext.noBackupFilesDir, namespace)
    private val file = AtomicFile(File(directory, "keys.v1"))
    private val aad = "USUALS/KEYSTORE/1\u0000${context.packageName}".toByteArray()
    private val lock = locks.computeIfAbsent(directory.absolutePath) { Any() }
    private val json = Json { encodeDefaults = true }
    fun get(name: String): String? = transaction { entries -> entries[name] }
    fun put(name: String, value: String?) = transaction { entries ->
        require(name.length <= 200)
        if (value == null) entries.remove(name) else entries[name] = value
        Unit
    }
    /** One wrapped-file transaction, so a read-modify-write of several entries is crash-safe. */
    fun <T> transaction(block: (MutableMap<String, String>) -> T): T = synchronized(lock) {
        reporting {
            if (!directory.isDirectory && !directory.mkdirs()) throw VaultException(VaultProblem.WRITE_FAILED)
            Os.chmod(directory.absolutePath, 448) // 0700
            RandomAccessFile(File(directory, "lock"), "rw").use { lockFile -> lockFile.channel.lock().use {
                val existing = file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()
                val key = keys.find(alias) ?: if (existing) throw VaultException(VaultProblem.KEY_LOST) else keys.create(alias)
                val state = if (existing) {
                    val encoded = file.openRead().use { input ->
                        require(input.available() <= MAX_BYTES + 64)
                        input.readBytes()
                    }
                    if (encoded.size < 33 || !encoded.copyOfRange(0, 5).contentEquals(MAGIC)) throw VaultException(VaultProblem.CORRUPT)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encoded.copyOfRange(5, 17)))
                    cipher.updateAAD(aad)
                    json.decodeFromString<VaultState>(cipher.doFinal(encoded.copyOfRange(17, encoded.size)).toString(Charsets.UTF_8))
                } else VaultState()
                val entries = state.entries.toMutableMap()
                val result = block(entries)
                if (!existing || entries != state.entries) {
                    val plaintext = json.encodeToString(VaultState(entries)).toByteArray()
                    if (plaintext.size > MAX_BYTES) throw VaultException(VaultProblem.WRITE_FAILED)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key); cipher.updateAAD(aad)
                    require(cipher.iv.size == 12)
                    val encoded = MAGIC + cipher.iv + cipher.doFinal(plaintext)
                    val output = file.startWrite()
                    try {
                        output.write(encoded); file.finishWrite(output)
                        Os.chmod(file.baseFile.absolutePath, 384) // 0600
                    } catch (error: Throwable) { file.failWrite(output); throw error }
                }
                result
            } }
        }
    }
    /**
     * Starts over from a vault that can never be read again; true when it had to. A Keystore that is only busy or
     * restarting throws instead and keeps the file, because the next attempt may open it.
     */
    fun resetUnreadable(): Boolean = synchronized(lock) {
        try { get("client"); return@synchronized false }
        catch (problem: VaultException) {
            if (problem.problem !in setOf(VaultProblem.KEY_LOST, VaultProblem.CORRUPT)) throw problem
        }
        startOver()
        true
    }
    /** Deletes the file and its key, whatever they hold. */
    fun startOver() = synchronized(lock) {
        reporting {
            RandomAccessFile(File(directory, "lock"), "rw").use { lockFile -> lockFile.channel.lock().use {
                file.delete()
                keys.delete(alias)
            } }
        }
    }
    private inline fun <T> reporting(block: () -> T): T = try { block() }
        catch (error: VaultException) { throw error }
        catch (_: AEADBadTagException) { throw VaultException(VaultProblem.CORRUPT) }
        catch (_: KeyPermanentlyInvalidatedException) { throw VaultException(VaultProblem.KEY_LOST) }
        catch (_: java.security.GeneralSecurityException) { throw VaultException(VaultProblem.KEY_UNAVAILABLE) }
        // How the Keystore reports that it could not create a key.
        catch (_: java.security.ProviderException) { throw VaultException(VaultProblem.KEY_UNAVAILABLE) }
        catch (_: java.io.IOException) { throw VaultException(VaultProblem.WRITE_FAILED) }
        catch (_: android.system.ErrnoException) { throw VaultException(VaultProblem.WRITE_FAILED) }
        catch (_: IllegalArgumentException) { throw VaultException(VaultProblem.CORRUPT) }
    override fun toString() = "SyncVault([redacted])"
    private companion object {
        val locks = ConcurrentHashMap<String, Any>()
        const val ALIAS = "usuals_sync_wrap_v1"
        const val MAX_BYTES = 16 * 1024 * 1024
        val MAGIC = byteArrayOf(67, 77, 68, 75, 1)
    }
}
/** Vaults written while households existed also hold their usage counters; they are dropped on the next write. */
@Serializable private data class VaultState(val entries: Map<String, String> = emptyMap(), val counts: Map<String, Int> = emptyMap())
/** The wrapping keys behind a [SyncVault]. */
interface VaultKeys {
    /** The key, or null when the Keystore says there is none. Any other failure throws. */
    fun find(alias: String): SecretKey?
    fun create(alias: String): SecretKey
    fun delete(alias: String)
}
private object KeystoreVaultKeys : VaultKeys {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    // Not containsAlias: it answers false when the Keystore fails, which would make a busy service look like a lost key.
    override fun find(alias: String) = store().getKey(alias, null) as? SecretKey
    override fun create(alias: String): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
    }.generateKey()
    override fun delete(alias: String) = store().deleteEntry(alias)
}
/** KEY_LOST and CORRUPT never recover. KEY_UNAVAILABLE and WRITE_FAILED may, so nothing is deleted for them. */
enum class VaultProblem { KEY_LOST, KEY_UNAVAILABLE, CORRUPT, WRITE_FAILED }
class VaultException(val problem: VaultProblem) : RuntimeException(problem.name)
