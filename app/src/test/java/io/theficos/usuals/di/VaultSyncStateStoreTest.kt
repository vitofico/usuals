package io.theficos.usuals.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.auth.SyncVault
import io.theficos.usuals.auth.VaultException
import io.theficos.usuals.auth.VaultKeys
import io.theficos.usuals.sync.*
import java.io.File
import java.security.KeyStoreException
import java.security.ProviderException
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the account connection survives when the Keystore fails: for good, or only for a moment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VaultSyncStateStoreTest {
    private class Keys : VaultKeys {
        val held = mutableMapOf<String, SecretKey>()
        var failure: Exception? = null
        override fun find(alias: String): SecretKey? { failure?.let { throw it }; return held[alias] }
        override fun create(alias: String): SecretKey {
            failure?.let { throw it }
            return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { held[alias] = it }
        }
        override fun delete(alias: String) { held.remove(alias) }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "test-" + UUID.randomUUID()
    private val file = File(context.noBackupFilesDir, "$name/keys.v1")
    private val keys = Keys()
    private fun open() = VaultSyncStateStore(context, SyncVault(context, name, keys))
    private val info = InstanceInfo(name = "Usuals", server = ServerInfo(Wire.hash(byteArrayOf(1)), Wire.hash(byteArrayOf(2))), accounts = true, ai = false)
    private val connection = ServerConnection("https://usuals.example.org", info, "alice", "token", 20000)

    @Test fun `a Keystore that cannot create the key leaves the phone signed out instead of stopping the app`() {
        keys.failure = ProviderException("Keystore key generation failed")
        val store = open()
        store.prune()
        assertThat(store.read()).isEqualTo(ClientState())
    }

    @Test fun `a passing Keystore failure at startup keeps the connection`() {
        open().update { it.copy(connection = connection) }
        val before = file.readBytes()
        keys.failure = KeyStoreException("busy")
        val store = open()
        store.prune()
        assertThat(store.read()).isEqualTo(ClientState())
        assertThrows(VaultException::class.java) { store.update { it.copy(connecting = null) } }
        assertThat(file.readBytes()).isEqualTo(before)

        keys.failure = null
        assertThat(store.read().connection).isEqualTo(connection)
    }

    @Test fun `a lost key and a damaged file start over`() {
        for (damage in listOf({ keys.held.clear() }, { file.writeBytes(file.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() }) })) {
            open().update { it.copy(connection = connection) }
            damage()
            val store = open()
            assertThat(store.read()).isEqualTo(ClientState())
            store.prune()
            assertThat(store.update { it.copy(connection = connection) }.connection).isEqualTo(connection)
            assertThat(open().read().connection).isEqualTo(connection)
        }
    }

    @Test fun `signing in again replaces a connection whose key never opens`() {
        open().update { it.copy(connection = connection) }
        val broken = keys.held.toMap()
        val refusing = object : VaultKeys by keys {
            override fun find(alias: String) = keys.find(alias)?.also { if (it in broken.values) throw KeyStoreException("invalid key blob") }
        }
        val store = VaultSyncStateStore(context, SyncVault(context, name, refusing))
        store.prune()
        assertThat(store.read()).isEqualTo(ClientState())
        val attempt = PendingConnection("https://usuals.example.org", info, ConnectTicket("ticket", "poll", 20000), "verifier", SyncCrypto.device())
        store.update { it.copy(connecting = attempt) }
        assertThat(store.read().connecting).isEqualTo(attempt)
        assertThat(store.read().connection).isNull()
    }
}
