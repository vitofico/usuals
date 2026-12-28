package io.theficos.usuals.di

import androidx.room.withTransaction
import io.theficos.usuals.data.local.*
import io.theficos.usuals.llm.ModelImage
import io.theficos.usuals.ui.history.ScopedHistoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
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
    private fun <T> observeAfterRecovery(source: () -> Flow<T>) = flow {
        tryRecovery()
        var first = true
        source().collect { snapshot ->
            emit(snapshot)
            if (first) {
                first = false
                if (!recoveryState.value.pending) receipts.maintain()
            }
        }
    }
    override fun observeShopping() = observeAfterRecovery(delegate::observeShopping)
    override fun observe() = observeAfterRecovery(delegate::observe)
    override suspend fun retryRecovery() { recover() }
    override suspend fun discardRecovery() = withContext(Dispatchers.IO) { restoring.withLock { journal?.clear(); recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus() } }
    override suspend fun exportSummary(): io.theficos.usuals.ui.history.ArchiveSummary {
        recover()
        return receipts.exportSummary()
    }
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
    private data class Prepared(val base: String, val receipts: Int = 0, val legacy: Boolean = false)
    private fun prepared(text: String, retain: MutableList<ArchivedReceipt>? = null): Prepared {
        ShoppingArchiveContract.checkSize(text)
        val root = Json.parseToJsonElement(text).jsonObject
        if ("occasionPacks" in root) return Prepared(text)
        val version = root["formatVersion"]?.jsonPrimitive?.intOrNull
        if (version != 4) return Prepared(text, legacy = version == 1)
        val entries = root.getValue("receipts").jsonArray
        val shared = root.getValue("lists").jsonArray.map { it.jsonObject }.filter { it["shared"]?.jsonPrimitive?.booleanOrNull == true }
            .map { it.getValue("id").jsonPrimitive.content }.toSet()
        val trips = root.getValue("trips").jsonArray.map { it.jsonObject }.map { it.getValue("listId").jsonPrimitive.content to it.getValue("id").jsonPrimitive.content }.toSet()
        val seen = mutableSetOf<Pair<String, String>>()
        for (entry in entries) {
            val value = entry.jsonObject
            val scope = value.getValue("listId").jsonPrimitive.content
            val trip = value.getValue("tripId").jsonPrimitive.content
            require((scope to trip) in trips && seen.add(scope to trip))
            val encoded = value.getValue("jpeg").jsonPrimitive.content
            require(encoded.length <= ModelImage.MAX_BYTES * 4 / 3 + 8)
            val photo = images.preparePhoto(Base64.getDecoder().decode(encoded))
            // A preview validates every image but retains only trip identities.
            retain?.add(ArchivedReceipt(scope, trip, photo, scope in shared))
        }
        return Prepared(JsonObject(root - "receipts" + ("formatVersion" to JsonPrimitive(3))).toString(), entries.size)
    }
    override suspend fun previewJson(text: String): ShoppingArchivePreview = withContext(Dispatchers.IO) {
        val (base, count) = prepared(text)
        delegate.previewJson(base).copy(receipts = count)
    }
    override suspend fun importJson(text: String) = importReviewedJson(text, database.listDao().selected())
    override suspend fun importReviewedJson(text: String, scope: String) = withContext(Dispatchers.IO) { restoring.withLock {
        recoverLocked()
        val account = binding()
        val photos = mutableListOf<ArchivedReceipt>()
        val input = prepared(text, photos)
        val destination = scope.takeIf { input.legacy }
        delegate.previewJson(input.base)
        requireBinding(account)
        requireDestination(input, destination)
        journal?.stage(text, account, destination)
        try { apply(input, photos, account, destination); journal?.clear(); recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus() }
        catch (failure: Exception) { recoveryState.value = io.theficos.usuals.ui.history.ArchiveRecoveryStatus(journal != null, failure is ShoppingArchiveFailure && failure.problem == ArchiveProblem.RECOVERY); throw failure }
    } }
    private suspend fun requireDestination(input: Prepared, destination: String?) {
        if (input.legacy && (destination == null || destination != database.listDao().selected() ||
                database.listDao().find(destination)?.archived != false)) throw ShoppingArchiveFailure(ArchiveProblem.RECOVERY)
    }
    private suspend fun apply(input: Prepared, photos: List<ArchivedReceipt>, expected: String, destination: String?) {
        // If any non-Room write fails, the journal remains and the next attempt finishes the same import.
        commit {
            requireBinding(expected)
            database.withTransaction {
                requireBinding(expected)
                requireDestination(input, destination)
                delegate.importJson(input.base)
                receipts.importPhotos(photos)
            }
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
        val pending = journal?.readEntry(account) ?: return
        val photos = mutableListOf<ArchivedReceipt>()
        val input = prepared(pending.text, photos)
        apply(input, photos, account, pending.destination)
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
