package io.theficos.usuals.di

import android.content.Context
import io.theficos.usuals.ui.shopping.*
import kotlinx.serialization.json.*
import io.theficos.usuals.data.local.ArchiveProblem
import io.theficos.usuals.data.local.HistoryRepository
import io.theficos.usuals.data.local.ShoppingArchiveContract
import io.theficos.usuals.data.local.ShoppingArchiveFailure
import io.theficos.usuals.data.local.ShoppingArchivePreview
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.parse.UtteranceParser
import io.theficos.usuals.ui.history.ScopedHistoryStore
import io.theficos.usuals.ui.history.PromptMemory
import io.theficos.usuals.ui.list.SmartStore

class RepositoryHistoryStore(
    private val repository: HistoryRepository,
    private val parser: UtteranceParser,
    private val smart: SmartStore,
    private val tools: ShoppingToolsStore? = null,
    private val deletionSupported: suspend (String) -> Boolean = { true },
) : ScopedHistoryStore, io.theficos.usuals.ui.history.ShoppingDocumentSource {
    private val json = Json { encodeDefaults = true }
    override suspend fun rebuy(rows: List<io.theficos.usuals.model.Purchase>, scope: String): Int = smart.addAgain(rows.map {
        SavedShoppingItem(it.id.value, it.name, it.quantity?.amount, it.quantity?.unit?.name, it.gtin?.value)
    }, scope)
    override fun observe() = repository.observe()
    override fun observeShopping() = repository.observeShopping()
    override suspend fun finish(onlyIds: Set<ItemId>?) = smart.finish(onlyIds)
    override suspend fun finishVersions(versions: List<io.theficos.usuals.model.ItemVersion>, onlyIds: Set<io.theficos.usuals.model.ItemId>?) = smart.finishVersions(versions, onlyIds)
    override suspend fun undo(tripId: String) = smart.undo(tripId)
    override suspend fun deleteTrip(tripId: String, scope: String): Boolean {
        if (!deletionSupported(scope)) throw io.theficos.usuals.ui.history.HistoryDeletionUnsupported()
        return repository.deleteTrip(tripId, scope)
    }
    override suspend fun selectedName() = repository.selectedName()
    override suspend fun listName(scope: String) = repository.listName(scope)
    private data class Archive(val shopping: String?, val personal: PortableShoppingPreferences?)

    private fun decodeArchive(text: String): Archive {
        ShoppingArchiveContract.checkSize(text)
        val root = json.parseToJsonElement(text).jsonObject
        val version = (root["formatVersion"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        if ("occasionPacks" in root) {
            if (version != 1) throw ShoppingArchiveFailure(ArchiveProblem.VERSION)
            require(root.keys == setOf("formatVersion", "occasionPacks"))
            val packs = json.decodeFromJsonElement<List<OccasionPack>>(root.getValue("occasionPacks"))
            return Archive(null, PortableShoppingPreferences(packs = packs))
        }
        // ReceiptHistoryStore has already separated any attachments from a version 4 archive.
        return when (version) {
            1, 2 -> Archive(text, null)
            3 -> Archive(
                JsonObject(root - "personalShopping" + ("formatVersion" to JsonPrimitive(2))).toString(),
                json.decodeFromJsonElement<PortableShoppingPreferences>(root.getValue("personalShopping")),
            )
            else -> throw ShoppingArchiveFailure(ArchiveProblem.VERSION)
        }
    }

    override suspend fun previewJson(text: String): ShoppingArchivePreview {
        val archive = decodeArchive(text)
        archive.personal?.let { requireNotNull(tools).validateImport(it) }
        return archive.shopping?.let { repository.previewJson(it) } ?: ShoppingArchivePreview(emptyList())
    }
    override suspend fun exportJson(): String = shoppingDocument().toString().also(io.theficos.usuals.data.local.ShoppingArchiveContract::checkSize)
    override suspend fun shoppingDocument(): JsonObject {
        val root = repository.exportDocument()
        val personal = tools ?: return root
        check(!personal.state.value.unavailable)
        return JsonObject(root + mapOf("formatVersion" to JsonPrimitive(3),
            "personalShopping" to json.encodeToJsonElement(personal.state.value.portable)))
    }
    override suspend fun importJson(text: String) {
        val archive = decodeArchive(text)
        archive.shopping?.let { shopping ->
            archive.personal?.let { requireNotNull(tools).validateImport(it) }
            repository.importJson(shopping)
        }
        archive.personal?.let { requireNotNull(tools).importPortable(it) }
    }
    override fun pastItemCount(text: String) = parser.parse(text).size
    override suspend fun importPast(text: String, date: Long) = repository.importPast(parser.parse(text), date)
    override suspend fun importPast(text: String, date: Long, operationId: String, scope: String) = repository.importPast(parser.parse(text), date, operationId, scope)
}

class PreferencePromptMemory(context: Context) : PromptMemory {
    private val prefs = context.getSharedPreferences("history_prompts", Context.MODE_PRIVATE)
    fun migrateScope(scope: String) = synchronized(this) {
        if (prefs.getBoolean("scope_migrated", false)) return@synchronized
        val scopedKey = Regex("^[0-9a-fA-F-]{36}:")
        check(prefs.edit().apply {
            prefs.all.forEach { (key, value) ->
                if (value is String && !scopedKey.containsMatchIn(key)) {
                    putString("$scope:$key", value)
                    remove(key)
                }
            }
            putBoolean("scope_migrated", true)
        }.commit())
    }
    override fun claim(type: String, batch: String): Boolean = synchronized(this) {
        if (prefs.getString(type, null) == batch) return@synchronized false
        prefs.edit().putString(type, batch).apply()
        true
    }
}
