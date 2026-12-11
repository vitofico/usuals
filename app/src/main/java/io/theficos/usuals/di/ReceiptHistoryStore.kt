package io.theficos.usuals.di

import androidx.room.withTransaction
import io.theficos.usuals.data.local.*
import io.theficos.usuals.llm.ModelImage
import io.theficos.usuals.ui.history.ScopedHistoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.Base64

/** Shopping facts are snapshotted under Room; attachment reads never hold its write lock. */
internal class ReceiptHistoryStore(private val delegate: ScopedHistoryStore, private val receipts: RepositoryReceiptStore,
    private val database: UsualsDatabase, private val images: AndroidRecipeImportFiles,
    private val journal: ArchiveRestoreJournal? = null, private val binding: () -> String = { "local" },
    private val commit: suspend (suspend () -> Unit) -> Unit = { it() }) : ScopedHistoryStore by delegate {
    private val restoring = Mutex()
    private val recoveryState = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.ui.history.ArchiveRecoveryStatus())
    override val recovery = recoveryState
    private suspend fun tryRecovery() { try { recover() } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Exception) { } }
    override fun observeShopping() = flow { tryRecovery(); receipts.maintain(); emitAll(delegate.observeShopping()) }
    override fun observe() = flow { tryRecovery(); receipts.maintain(); emitAll(delegate.observe()) }
    override suspend fun retryRecovery() { recover() }
    override suspend fun discardRecovery() = withContext(Dispatchers.IO) { restoring.withLock { journal?.clear(); recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus() } }
    override suspend fun receiptCount() = receipts.photoCount()
    override suspend fun exportJson() = exportJson(true)
    override suspend fun exportJson(includeReceipts: Boolean): String {
        val output = java.io.ByteArrayOutputStream()
        writeArchive(output, includeReceipts)
        return output.toString(Charsets.UTF_8.name())
    }
    override suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) = withContext(Dispatchers.IO) {
        recover()
        val root = if (delegate is io.theficos.usuals.ui.history.ShoppingDocumentSource) delegate.shoppingDocument()
            else Json.parseToJsonElement(delegate.exportJson()).jsonObject
        val trips = root.getValue("trips").jsonArray.map { it.jsonObject }.groupBy({ it.getValue("listId").jsonPrimitive.content }, { it.getValue("id").jsonPrimitive.content })
        val bounded = BoundedArchiveOutput(output)
        bounded.write('{'.code)
        var first = true
        for ((key, value) in root) {
            if (!first) bounded.write(','.code)
            first = false
            bounded.write((JsonPrimitive(key).toString() + ":" + if (key == "formatVersion") "4" else value.toString()).toByteArray(Charsets.UTF_8))
        }
        bounded.write(",\"receipts\":[".toByteArray())
        if (includeReceipts) receipts.writePhotos(bounded, trips.mapValues { it.value.toSet() })
        bounded.write("]}".toByteArray())
    }
    private suspend fun prepared(text: String): Pair<String, List<ArchivedReceipt>> {
        ShoppingArchiveContract.checkSize(text)
        val root = Json.parseToJsonElement(text).jsonObject
        if (root["formatVersion"]?.jsonPrimitive?.intOrNull != 4) return text to emptyList()
        val entries = root.getValue("receipts").jsonArray
        val shared = root.getValue("lists").jsonArray.map { it.jsonObject }.filter { it["shared"]?.jsonPrimitive?.booleanOrNull == true }
            .map { it.getValue("id").jsonPrimitive.content }.toSet()
        val photos = entries.map { entry ->
            val value = entry.jsonObject
            val encoded = value.getValue("jpeg").jsonPrimitive.content
            require(encoded.length <= ModelImage.MAX_BYTES * 4 / 3 + 8)
            ArchivedReceipt(value.getValue("listId").jsonPrimitive.content, value.getValue("tripId").jsonPrimitive.content,
                images.preparePhoto(Base64.getDecoder().decode(encoded)), value.getValue("listId").jsonPrimitive.content in shared)
        }
        require(photos.map { it.scope to it.trip }.distinct().size == photos.size)
        val trips = root.getValue("trips").jsonArray.map { it.jsonObject }.map { it.getValue("listId").jsonPrimitive.content to it.getValue("id").jsonPrimitive.content }.toSet()
        require(photos.all { it.scope to it.trip in trips })
        return JsonObject(root - "receipts" + ("formatVersion" to JsonPrimitive(3))).toString() to photos
    }
    override suspend fun previewJson(text: String): ShoppingArchivePreview = withContext(Dispatchers.IO) {
        val (base, photos) = prepared(text)
        delegate.previewJson(base).copy(receipts = photos.size)
    }
    override suspend fun importJson(text: String) = withContext(Dispatchers.IO) { restoring.withLock {
        recoverLocked()
        val account = binding()
        val (base, photos) = prepared(text)
        delegate.previewJson(base)
        requireBinding(account)
        journal?.stage(text, account)
        try { apply(base, photos, account); journal?.clear(); recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus() }
        catch (failure: Exception) { recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus(journal != null, failure is ShoppingArchiveFailure && failure.problem == ArchiveProblem.RECOVERY); throw failure }
    } }
    private suspend fun apply(base: String, photos: List<ArchivedReceipt>, expected: String) {
        // If any non-Room write fails, the journal remains and the next attempt finishes the same import.
        commit {
            requireBinding(expected)
            database.withTransaction { requireBinding(expected); delegate.importJson(base); receipts.importPhotos(photos) }
        }
    }
    suspend fun recover() = withContext(Dispatchers.IO) { restoring.withLock {
        try { recoverLocked(); recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus() }
        catch (failure: Exception) {
            recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus(true, failure is ShoppingArchiveFailure && failure.problem == ArchiveProblem.RECOVERY)
            throw failure
        }
    } }
    private fun requireBinding(expected: String) { if (binding() != expected) throw ShoppingArchiveFailure(ArchiveProblem.RECOVERY) }
    private suspend fun recoverLocked() {
        val account = binding()
        val pending = journal?.read(account) ?: return
        val (base, photos) = prepared(pending)
        apply(base, photos, account)
        journal.clear()
    }
}

private class BoundedArchiveOutput(private val delegate: java.io.OutputStream) : java.io.OutputStream() {
    private var bytes = 0
    override fun write(value: Int) { checkSize(1); delegate.write(value) }
    override fun write(buffer: ByteArray, offset: Int, length: Int) { checkSize(length); delegate.write(buffer, offset, length) }
    private fun checkSize(length: Int) {
        if (length > ShoppingArchiveContract.MAX_BYTES - bytes) throw ShoppingArchiveFailure(ArchiveProblem.SIZE)
        bytes += length
    }
}
