package io.theficos.usuals.data.local

import androidx.room.withTransaction
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity
import io.theficos.usuals.parse.Normalizer
import io.theficos.usuals.parse.ParsedItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import io.theficos.usuals.sync.*
import java.util.UUID

class HistoryRepository(
    private val database: UsualsDatabase,
    private val items: ItemRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val replica: LocalReplica = LocalReplica(database),
) {
    private val dao = database.historyDao()
    private suspend fun listId() = database.listDao().selected()
    private val json = Json { encodeDefaults = true }

    fun observeShopping(): Flow<ShoppingSnapshot> = flow {
        val history = PurchaseHistoryReader(database)
        dao.observeShoppingInvalidations(SimpleSQLiteQuery("SELECT 1")).collect {
            emit(database.withTransaction {
                val scope = listId()
                val rows = items.items(scope)
                ShoppingSnapshot(scope, rows, history.read(scope))
            })
        }
    }
    fun observe(): Flow<HistorySnapshot> = observeShopping().map { it.history }

    suspend fun snapshot(): HistorySnapshot = database.withTransaction { snapshot(listId()) }
    suspend fun snapshot(scope: String): HistorySnapshot = database.withTransaction {
        HistorySnapshot(dao.trips(listId = scope).map { it.domain() }, dao.purchases(listId = scope).map { it.domain() },
            dao.preferences(listId = scope).map { it.domain() }, dao.aliases(listId = scope).map { it.domain() })
    }

    suspend fun finish(onlyIds: Set<ItemId>? = null, versions: List<ItemVersion>? = null): FinishedTrip? = database.withTransaction {
        items.reap()
        val state = replica.projection()
        if (versions != null) require(versions.all { it.list == listId() })
        val frozen = versions?.filter { onlyIds == null || ItemId(it.id) in onlyIds }?.map { version ->
            io.theficos.usuals.sync.Row(version.id, Json.parseToJsonElement(version.facts).jsonObject, version.fields, version.lifecycle)
        } ?: database.itemDao().active(listId = listId()).filter { it.checked && (onlyIds == null || ItemId(it.id) in onlyIds) }.map { state.rows.getValue(it.id) }
        val checked = frozen.filter { it.facts["checked"]?.jsonPrimitive?.booleanOrNull == true }
        if (checked.isEmpty()) return@withTransaction null
        val trip = TripEntity(newId(), clock(), listId())
        val result = replica.submit("finish") { _, _ -> buildJsonObject {
            put("tripId", trip.id); put("closedAt", trip.closedAt)
            put("rows", JsonArray(checked.map { row ->
                buildJsonObject {
                    put("id", row.id); put("facts", row.facts)
                    put("expectedLifecycle", row.lifecycle?.let(::JsonPrimitive) ?: JsonNull)
                    put("expectedFields", JsonObject(row.revisions.mapValues { it.value?.let(::JsonPrimitive) ?: JsonNull }))
                }
            }))
        } }
        require(result.outcome in setOf(Outcome.APPLIED, Outcome.CONFLICT, Outcome.NO_OP))
        val close = result.projection.closes.values.firstOrNull { it.tripId == trip.id } ?: return@withTransaction null
        val agedOut = close.itemIds.count { result.projection.purchases[it]?.string("tripId") != trip.id }
        FinishedTrip(trip.domain(), close.itemIds.size, agedOut)
    }

    suspend fun undo(tripId: String): Boolean = database.withTransaction {
        val state = replica.projection()
        val close = state.closes.entries.firstOrNull { it.value.tripId == tripId && it.key !in state.cancelledCloses } ?: return@withTransaction false
        replica.submit("undo") { _, _ -> buildJsonObject { put("finishId", close.key); put("tripId", tripId) } }.outcome == Outcome.APPLIED
    }

    suspend fun deleteTrip(tripId: String, scope: String): Boolean = database.withTransaction {
        if (listId() != scope || database.listDao().find(scope)?.archived != false) return@withTransaction false
        replica.submitTo(scope, "delete_trip", buildJsonObject { put("tripId", tripId) }).outcome in setOf(Outcome.APPLIED, Outcome.NO_OP)
    }

    suspend fun importPast(parsed: List<ParsedItem>, boughtAt: Long, operationId: String? = null, expectedScope: String? = null): FinishedTrip? = database.withTransaction {
        if (expectedScope != null) require(listId() == expectedScope)
        if (parsed.isEmpty()) return@withTransaction null
        val trip = TripEntity(operationId ?: newId(), boughtAt, listId())
        dao.trips(trip.listId).firstOrNull { it.id == trip.id }?.let { existing ->
            return@withTransaction FinishedTrip(existing.domain(), dao.purchases(trip.listId).count { it.tripId == trip.id })
        }
        val aliases = dao.aliases(listId()).associate { it.fromKey to it.toKey }
        val purchases = parsed.mapIndexed { index, draft ->
            require(draft.name.isNotBlank())
            purchase(ItemEntity(id = if (operationId == null) newId() else UUID.nameUUIDFromBytes("$operationId:$index".toByteArray()).toString(), rawText = draft.name, name = draft.name,
                normalizedName = Normalizer.normalize(draft.name), quantityAmount = draft.quantity?.amount,
                quantityUnit = draft.quantity?.unit?.name, checked = true, checkedAt = boughtAt,
                createdAt = boughtAt, updatedAt = boughtAt), trip, aliases)
        }
        // A long past list becomes bounded intents, and the list is rewritten once.
        replica.submitAll(trip.listId, "import", purchases.chunked(99).map { batch -> buildJsonObject {
            put("trips", JsonArray(listOf(buildJsonObject { put("id", trip.id); put("closedAt", trip.closedAt) })))
            put("purchases", JsonArray(batch.map { it.facts() }))
        } }).forEach { require(it.outcome == Outcome.APPLIED) }
        FinishedTrip(trip.domain(), purchases.size)
    }

    suspend fun savePreference(value: ItemPreference, version: ItemVersion? = null) = items.savePreference(value.entity().copy(listId = listId()), version)
    suspend fun saveAlias(value: ItemAlias) = items.saveAlias(ItemAliasEntity(value.fromKey, value.toKey, listId()))

    suspend fun exportJson(): String = exportDocument().toString().also(ShoppingArchiveContract::checkSize)
    suspend fun exportDocument(): JsonObject {
        val archive = database.withTransaction {
            val lists = database.listDao().all().ifEmpty { listOf(ListEntity(LOCAL_LIST_ID, "")) }
            ShoppingArchive(formatVersion = 2,
                selectedListId = listId(), lists = lists.map { ArchiveList(it.id, it.name, it.synced, it.color, it.archived) },
                items = lists.flatMap { dao.allItems(it.id) }, trips = lists.flatMap { dao.trips(it.id) },
                purchases = lists.flatMap { dao.purchases(it.id) }, preferences = lists.flatMap { dao.preferences(it.id) },
                aliases = lists.flatMap { dao.aliases(it.id) })
        }
        // Encoding holds no Room lock: edits can proceed while a large snapshot is serialized.
        return json.encodeToJsonElement(archive).jsonObject
    }

    suspend fun selectedName(): String = database.listDao().find(listId())?.name.orEmpty()
    suspend fun listName(scope: String): String = database.listDao().find(scope)?.name.orEmpty()

    suspend fun previewJson(text: String): ShoppingArchivePreview = database.withTransaction {
        ShoppingArchiveContract.checkSize(text)
        val archive = json.decodeFromString<ShoppingArchive>(text)
        if (archive.formatVersion !in 1..2) throw ShoppingArchiveFailure(ArchiveProblem.VERSION)
        val manifests = if (archive.formatVersion == 1) listOf(ArchiveList(listId(), selectedName())) else archive.lists
        require(manifests.isNotEmpty() && manifests.distinctBy { it.id }.size == manifests.size)
        val scopes = manifests.map { it.id }.toSet()
        if (archive.formatVersion == 2) require(archive.items.all { it.listId in scopes } && archive.trips.all { it.listId in scopes } &&
            archive.purchases.all { it.listId in scopes } && archive.preferences.all { it.listId in scopes } && archive.aliases.all { it.listId in scopes })
        var agedOut = 0
        val destinations = database.listDao().all()
        val previews = manifests.map { manifest ->
            require(manifest.id.isNotBlank() && manifest.name.length <= 100 && (manifest.color == null || ListColor.fromId(manifest.color) != null))
            val destinationPlan = destinations.archiveDestination(manifest.id, manifest.shared)
            val copy = destinationPlan.copyRequired
            val destination = destinationPlan.existing?.id
            fun <T> scoped(values: List<T>, id: (T) -> String) = if (archive.formatVersion == 1) values else values.filter { id(it) == manifest.id }
            val part = archive.copy(formatVersion = 1, lists = emptyList(),
                items = scoped(archive.items) { it.listId }, trips = scoped(archive.trips) { it.listId },
                purchases = scoped(archive.purchases) { it.listId }, preferences = scoped(archive.preferences) { it.listId },
                aliases = scoped(archive.aliases) { it.listId }).rebind(destination ?: manifest.id)
            validate(part)
            validateAliases(destination?.let { dao.aliases(it).associate { alias -> alias.fromKey to alias.toKey } }.orEmpty() + part.aliases.associate { it.fromKey to it.toKey })
            val purchases = destination?.let { dao.purchases(it).map { row -> row.portableIdentity() }.associateBy { it.id } }.orEmpty()
            val trips = destination?.let { dao.trips(it).associateBy { it.id } }.orEmpty()
            require(part.purchases.all { purchases[it.id]?.let { saved -> saved == it } ?: true })
            require(part.trips.all { trips[it.id]?.let { saved -> saved == it } ?: true })
            val incoming = part.purchases.count { it.id !in purchases }
            agedOut += (purchases.size + incoming - Reducer.PURCHASE_HISTORY).coerceAtLeast(0)
            val oldItems = destination?.let { dao.allItems(it).associateBy { it.id } }.orEmpty()
            val skipped = part.purchases.count { it.id in purchases } + part.items.count { item ->
                (item.deletedAt == null && item.id in purchases) || oldItems[item.id]?.let { old ->
                    maxOf(item.updatedAt, item.deletedAt ?: Long.MIN_VALUE) <= maxOf(old.updatedAt, old.deletedAt ?: Long.MIN_VALUE)
                } == true
            }
            ArchiveListPreview(manifest.name, copy, part.items.size, part.trips.size, incoming, skipped,
                existing = destination != null, destinationName = destination?.let { database.listDao().find(it)?.name } ?: manifest.name)
        }
        ShoppingArchivePreview(previews, agedOut = agedOut)
    }

    /** A shopping archive cannot select a relay or restore device authority. */
    suspend fun importJson(text: String) {
        ShoppingArchiveContract.checkSize(text)
        val decoded = json.decodeFromString<ShoppingArchive>(text)
        if (decoded.formatVersion !in 1..2) throw ShoppingArchiveFailure(ArchiveProblem.VERSION)
        database.withTransaction {
            if (decoded.formatVersion == 1) {
                importArchive(decoded.rebind(listId()))
            } else {
                require(decoded.lists.isNotEmpty())
                require(decoded.lists.map { it.id }.distinct().size == decoded.lists.size)
                val ids = decoded.lists.map { it.id }.toSet()
                require(decoded.items.all { it.listId in ids } && decoded.trips.all { it.listId in ids } &&
                    decoded.purchases.all { it.listId in ids } && decoded.preferences.all { it.listId in ids } && decoded.aliases.all { it.listId in ids })
                require(decoded.selectedListId == null || decoded.selectedListId in ids)
                val emptyDestination = dao.allItems(listId()).isEmpty() &&
                    dao.trips(listId()).isEmpty() && dao.purchases(listId()).isEmpty() &&
                    dao.preferences(listId()).isEmpty() && dao.aliases(listId()).isEmpty()
                val destinations = database.listDao().all()
                val copies = decoded.lists.map { manifest ->
                    require(manifest.id.isNotBlank() && manifest.name.length <= 100 && (manifest.color == null || ListColor.fromId(manifest.color) != null))
                    val plan = destinations.archiveDestination(manifest.id, manifest.shared)
                    val copied = plan.existing ?: ListEntity(if (plan.copyRequired) UUID.randomUUID().toString() else manifest.id,
                        manifest.name, archiveSource = manifest.id, color = manifest.color, archived = manifest.archived)
                    val part = decoded.copy(formatVersion = 1, lists = emptyList(),
                        items = decoded.items.filter { it.listId == manifest.id }, trips = decoded.trips.filter { it.listId == manifest.id },
                        purchases = decoded.purchases.filter { it.listId == manifest.id }, preferences = decoded.preferences.filter { it.listId == manifest.id },
                        aliases = decoded.aliases.filter { it.listId == manifest.id }).rebind(copied.id)
                    validate(part)
                    copied to part
                }
                // Validate every manifest before inserting any scope or shopping fact.
                for ((list, part) in copies) {
                    if (database.listDao().find(list.id) == null) database.listDao().insert(list)
                    importArchive(part)
                }
                if (emptyDestination) {
                    val source = decoded.selectedListId ?: decoded.lists.first().id
                    // A local list of the same id that is archived takes the import but is never selected.
                    copies[decoded.lists.indexOfFirst { it.id == source }].first.takeIf { !it.archived }
                        ?.let { database.listDao().select(ListSelectionEntity(listId = it.id)) }
                }
            }
        }
    }

    private suspend fun importArchive(archive: ShoppingArchive) {
        validate(archive)
        val scope = archive.items.firstOrNull()?.listId ?: archive.trips.firstOrNull()?.listId ?:
            archive.preferences.firstOrNull()?.listId ?: archive.aliases.firstOrNull()?.listId ?: listId()
        val existingPurchases = dao.purchases(scope).map { it.portableIdentity() }.associateBy { it.id }
        val existingTrips = dao.trips(scope).associateBy { it.id }
        require(archive.purchases.all { existingPurchases[it.id]?.let { existing -> existing == it } ?: true })
        require(archive.trips.all { existingTrips[it.id]?.let { existing -> existing == it } ?: true })
        validateAliases(dao.aliases(scope).associate { it.fromKey to it.toKey } + archive.aliases.associate { it.fromKey to it.toKey })
        val state = replica.projection(scope)
        val aliases = state.aliases + archive.aliases.associate { it.fromKey to it.toKey }
        val changed = archive.items.filter { item ->
            if (item.deletedAt == null && item.id in existingPurchases) false
            else database.itemDao().find(item.id, scope)?.let { existing ->
                maxOf(item.updatedAt, item.deletedAt ?: Long.MIN_VALUE) > maxOf(existing.updatedAt, existing.deletedAt ?: Long.MIN_VALUE)
            } ?: true
        }.withoutListed(state, aliases)
        val patches = changed.map { item -> buildJsonObject {
            val row = state.rows[item.id]
            put("id", item.id); put("facts", item.facts(aliases))
            put("expectedLifecycle", row?.lifecycle?.let(::JsonPrimitive) ?: JsonNull)
            put("expected", JsonObject(row?.revisions.orEmpty().mapValues { it.value?.let(::JsonPrimitive) ?: JsonNull }))
            put("archived", item.deletedAt != null); put("deleted", item.deletedAt != null)
        } }
        val tripFacts = archive.trips.filter { it.id !in existingTrips }.map { buildJsonObject { put("id", it.id); put("closedAt", it.closedAt) } }
        val purchaseFacts = archive.purchases.filter { it.id !in existingPurchases }.map { it.facts() }
        // Preserve parent-before-child order while bounding each encrypted import command; the list is rewritten once.
        val chunks = tripFacts.chunked(100).map { batch -> buildJsonObject { put("trips", JsonArray(batch)) } } +
            (patches.map { "rows" to it } + purchaseFacts.map { "purchases" to it }).chunked(100).map { batch -> buildJsonObject {
                batch.groupBy({ it.first }, { it.second }).forEach { (kind, values) -> put(kind, JsonArray(values)) }
            } }
        if (chunks.isNotEmpty()) replica.submitAll(scope, "import", chunks).forEach { require(it.outcome == Outcome.APPLIED) }
        items.savePreferences(archive.preferences)
        // One alias intent carries every pair: each expects the list's alias revision, so a second would be stale.
        if (archive.aliases.isNotEmpty()) require(replica.submitTo(scope, "alias", buildJsonObject {
            put("expected", replica.projection(scope).aliasRevision?.let(::JsonPrimitive) ?: JsonNull)
            put("delta", JsonObject(archive.aliases.associate { it.fromKey to JsonPrimitive(it.toKey) }))
        }).outcome == Outcome.APPLIED)
    }

    /**
     * Archive rows are matched by id, so the same groceries can come back under another id. An open row the
     * list already has, or that came earlier in the archive, is left out: a list holds each item open once,
     * and the aliases that follow are refused while it does not. Rows the list knows by id go first, and one
     * that is left out keeps its present name taken.
     */
    private fun List<ItemEntity>.withoutListed(state: Projection, aliases: Map<String, String>): List<ItemEntity> {
        val listed = state.rows.filter { (id, row) -> !row.archived && id !in state.tombstones &&
            row.facts["checked"]?.jsonPrimitive?.booleanOrNull != true }
            .mapValues { (_, row) -> row.facts["key"]?.jsonPrimitive?.contentOrNull?.let { ItemIdentity.resolve(it, aliases) } }
        val open = (listed - map { it.id }.toSet()).values.filterNotNullTo(mutableSetOf())
        return sortedByDescending { it.id in state.rows }.filter { item ->
            val key = ItemIdentity.key(item.toItem(), aliases)
            val kept = item.deletedAt != null || item.checked || key.isBlank() || open.add(key)
            if (!kept) listed[item.id]?.let(open::add)
            kept
        }
    }

    private fun purchase(item: ItemEntity, trip: TripEntity, aliases: Map<String, String>): PurchaseEntity {
        val key = ItemIdentity.key(item.toItem(), aliases)
        return PurchaseEntity(item.id, trip.id, key, item.name, item.quantityAmount, item.quantityUnit,
            item.gtin, item.checkedAt ?: trip.closedAt, item.fromSuggestion, listId = trip.listId)
    }

    private fun validate(archive: ShoppingArchive) {
        require(archive.formatVersion == 1)
        fun validId(id: String) = id.isNotBlank() && id.length <= 500
        fun validKey(value: String) = value.isNotBlank() && value.length <= 1000
        fun quantity(amount: Double?, unit: String?) = (amount == null && unit == null) ||
            (amount != null && amount.isFinite() && amount >= 0 && enumOrNull<MeasureUnit>(unit) != null)
        fun barcode(gtin: String?) = gtin == null || Gtin.parse(gtin) != null
        require(archive.items.map { it.id }.distinct().size == archive.items.size)
        require(archive.trips.map { it.id }.distinct().size == archive.trips.size)
        require(archive.purchases.map { it.id }.distinct().size == archive.purchases.size)
        require(archive.preferences.map { it.key }.distinct().size == archive.preferences.size)
        require(archive.aliases.map { it.fromKey }.distinct().size == archive.aliases.size)
        val trips = archive.trips.map { it.id }.toSet()
        val purchases = archive.purchases.map { it.id }.toSet()
        require(archive.trips.all { validId(it.id) })
        require(archive.items.all { validId(it.id) && it.name.isNotBlank() && it.name.length <= 1000 &&
            quantity(it.quantityAmount, it.quantityUnit) && barcode(it.gtin) &&
            it.position.isFinite() && (it.deletedAt != null || it.id !in purchases) })
        require(archive.purchases.all { validId(it.id) && validKey(it.key) && it.name.isNotBlank() &&
            it.tripId in trips && quantity(it.amount, it.unit) && barcode(it.gtin) && it.normalizerVersion > 0 })
        require(archive.preferences.all { validKey(it.key) && (it.repeatEveryDays == null || it.repeatEveryDays > 0) })
        require(archive.aliases.all { validKey(it.fromKey) && validKey(it.toKey) })
        validateAliases(archive.aliases.associate { it.fromKey to it.toKey })
    }

    private fun validateAliases(aliases: Map<String, String>) {
        for (start in aliases.keys) {
            val visited = mutableSetOf<String>()
            var key = start
            while (true) {
                require(visited.add(key))
                val next = aliases[key] ?: break
                if (next == key) break
                key = next
            }
        }
    }
}

@Serializable
private data class ShoppingArchive(
    val formatVersion: Int,
    val lists: List<ArchiveList> = emptyList(),
    val selectedListId: String? = null,
    val items: List<ItemEntity> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
    val purchases: List<PurchaseEntity> = emptyList(),
    val preferences: List<ItemPreferenceEntity> = emptyList(),
    val aliases: List<ItemAliasEntity> = emptyList(),
)

@Serializable
/** [shared] is the archive's name for a list the server holds. */
private data class ArchiveList(val id: String, val name: String, val shared: Boolean = false, val color: String? = null, val archived: Boolean = false)

private fun ShoppingArchive.rebind(scope: String) = copy(formatVersion = 1, lists = emptyList(), selectedListId = null,
    items = items.map { it.copy(listId = scope) }, trips = trips.map { it.copy(listId = scope) },
    purchases = purchases.map { it.portableIdentity().copy(listId = scope) }, preferences = preferences.map { it.copy(listId = scope) },
    aliases = aliases.map { it.copy(listId = scope) })

// Older browser edits could leave a blank key. Preserve the display name and isolate unnameable items by purchase ID.
private fun PurchaseEntity.portableIdentity() = if (key.isNotBlank()) this else
    copy(key = Normalizer.normalize(name).ifBlank { "legacy-purchase:$id" })
