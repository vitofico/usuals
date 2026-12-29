package io.theficos.usuals.di

import android.content.Context
import io.theficos.usuals.auth.SyncVault
import io.theficos.usuals.auth.VaultException
import io.theficos.usuals.auth.VaultProblem
import io.theficos.usuals.sync.*
import java.io.File

/**
 * Keeps the account connection in the Keystore-wrapped vault. Only this store writes the entry, so the last state that
 * was read or written is kept: opening the vault asks the Keystore each time, and starting the app needs the state often.
 */
class VaultSyncStateStore(private val context: Context, private val vault: SyncVault) : SyncStateStore {
    /** A vault the Keystore will not open reads as signed out: nothing is removed, and the lists stay in Room. */
    override fun read(): ClientState = last ?: synchronized(this) {
        last ?: try { (vault.get("client")?.let(ClientState::decode) ?: ClientState()).also { last = it } } catch (_: VaultException) { ClientState() }
    }
    override fun update(change: (ClientState) -> ClientState): ClientState = synchronized(this) {
        try { write(change) } catch (problem: VaultException) {
            // Signing in again replaces a connection the Keystore refused to open in this whole run. That is the
            // way out when it never recovers.
            val signingIn = last == null && change(ClientState()).connecting != null
            if (!signingIn || problem.problem != VaultProblem.KEY_UNAVAILABLE) throw problem
            vault.startOver()
            write(change)
        }
    }
    private fun write(change: (ClientState) -> ClientState): ClientState =
        vault.transaction { entries ->
            val old = entries["client"]?.let(ClientState::decode) ?: ClientState()
            change(old).also { entries["client"] = Wire.json.encodeToString(ClientState.serializer(), it) }
        }.also { last = it }
    @Volatile private var last: ClientState? = null

    /**
     * Forgets what households left behind, keeping only the account connection. A vault that can never
     * be read again starts empty: the lists stay in Room and signing in again reconnects them. A
     * Keystore that refuses to answer is asked twice, and then leaves the phone signed out until it
     * answers, with the connection kept, instead of stopping the app.
     */
    fun prune() {
        try {
            synchronized(this) {
                try { write { it } } catch (_: VaultException) {
                    vault.resetUnreadable()
                    write { it }
                }
            }
        } catch (_: VaultException) { }
        File(context.applicationContext.noBackupFilesDir, "sync/envelopes").deleteRecursively()
    }
    override fun toString() = "VaultSyncStateStore([redacted])"
}
