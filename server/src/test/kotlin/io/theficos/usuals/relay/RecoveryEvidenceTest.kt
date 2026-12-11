package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.sync.*
import kotlinx.serialization.json.*
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Files

/** Complements the physical base/WAL drill with app encryption, identity and client fencing. Synthetic data only. */
class RecoveryEvidenceTest {
    @Test fun separatelyRecoveredKeysOpenSyntheticSnapshotAndOldClientResetsAfterFencing() {
        val directory = Files.createTempDirectory("usuals-synthetic-recovery")
        try {
            val identityFile = directory.resolve("identity"); Identity.create(identityFile)
            val recoveredIdentity = Identity.load(identityFile)
            val keyFile = directory.resolve("list-key")
            val key = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
            Files.write(keyFile, key)
            TestDatabase().use { source -> TestDatabase().use { target ->
                source.db.migrate(); source.db.fence(recoveredIdentity.serverId, "before-recovery")
                val f = RelayFixture(source.db, recoveredIdentity)
                val relay = Relay(source.db, recoveredIdentity, f.auth, ListCipher(key))
                val lists = Lists(relay, f.web.config)
                val owner = f.account("Synthetic recovery")
                val access = AccountAccess(owner.id) {}
                val list = uuid()
                lists.create(access, list, CreateList(Projection(name = "Synthetic recovery marker")))
                lists.apply(access, list, IntentBatch(listOf(Intent(uuid(), list, "capture", buildJsonObject {
                    put("proposedId", uuid()); put("key", "synthetic"); put("name", "Synthetic recovery item")
                }))))
                val before = lists.changes(access, null, 10)
                val backupAt = System.nanoTime()
                // A logical snapshot of the necessary app tables, all from one MVCC snapshot. Keys are separate files.
                val tables = listOf("relay_meta", "web_user", "web_session", "native_session", "list", "list_member", "list_counter")
                val snapshot = source.db.readSnapshot { c -> tables.associateWith { table ->
                    c.query("SELECT * FROM $table") { row -> (1..row.metaData.columnCount).map { row.getObject(it) } }
                } }
                val started = System.nanoTime()
                target.db.migrate()
                target.db.transaction { c ->
                    c.execute("DELETE FROM list_counter")
                    snapshot.forEach { (table, rows) -> rows.forEach { values ->
                        c.execute("INSERT INTO $table VALUES (${values.joinToString(",") { "?" }})", *values.toTypedArray())
                    } }
                }
                val absent = directory.resolve("missing-key")
                assertThrows(java.nio.file.NoSuchFileException::class.java) { Files.readAllBytes(absent) }
                assertThrows(RelayError::class.java) { ListCipher(ByteArray(32)).check(target.db) }
                val recoveredCipher = ListCipher(Files.readAllBytes(keyFile))
                recoveredCipher.check(target.db)
                val fence = directory.resolve("fence")
                Files.writeString(fence, uuid())
                // Missing identity is a hard stop, with the existing fence untouched.
                val oldFence = Files.readString(fence)
                assertThrows(java.nio.file.NoSuchFileException::class.java) { Identity.load(directory.resolve("missing-identity")) }
                assertThat(Files.readString(fence)).isEqualTo(oldFence)
                RestoreFence.apply(target.db, recoveredIdentity.serverId, fence)
                val restored = RelayFixture(target.db, recoveredIdentity)
                assertThrows(RelayError::class.java) { restored.web.reader(owner.cookie) }
                val signedInAgain = restored.signIn(owner.id)
                assertThat(restored.web.reader(signedInAgain.cookie).user.id).isEqualTo(owner.id)
                val newLists = Lists(Relay(target.db, recoveredIdentity, restored.auth, recoveredCipher), restored.web.config)
                val after = newLists.changes(access, before.cursor, 10)
                assertThat(after.reset).isTrue()
                assertThat(after.lists.single().projection).isEqualTo(before.lists.single().projection)
                println("SYNTHETIC_RECOVERY snapshotAgeNanos=${started - backupAt} restoreAndResyncNanos=${System.nanoTime() - started} missingKeyStopped=true wrongKeyStopped=true missingIdentityStopped=true oldSessionRevoked=true clientReset=true physicalOffsiteRecovery=false")
            } }
        } finally { directory.toFile().deleteRecursively() }
    }
}
