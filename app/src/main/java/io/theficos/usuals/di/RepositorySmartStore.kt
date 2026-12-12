package io.theficos.usuals.di

import io.theficos.usuals.data.local.HistoryRepository
import io.theficos.usuals.data.local.ItemRepository
import io.theficos.usuals.data.local.NewItem
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity
import io.theficos.usuals.parse.Normalizer
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.smart.*
import io.theficos.usuals.ui.list.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RepositorySmartStore(
    private val items: ItemRepository,
    private val history: HistoryRepository,
    private val categories: CategoryClassifier,
    private val ranker: HistoryRanker,
    private val repeats: RepeatPlanner,
    private val quantities: QuantityHints = QuantityHints(),
    private val offers: RepeatOffers = RepeatOffers(),
    private val similar: SimilarItems = SimilarItems(ranker),
    private val reviewRanker: ReviewRanker = ReviewRanker(),
    private val repeatDetails: (String, String) -> RepeatDetails? = { _, _ -> null },
    private val saveRepeatDetails: (String, String, RepeatDetails?) -> Unit = { _, _, _ -> },
    private val packSupported: suspend (String) -> Boolean = { true },
    private val corrections: CategoryCorrections = CategoryCorrections(),
    private val correctionScope: (String) -> String = { it },
) : SmartStore {
    private val maintenance = Mutex()
    override fun review(now: Long, history: HistorySnapshot, active: List<Item>) = reviewRanker.rank(now, history, active)

    override suspend fun addReviewed(key: String, scope: String, now: Long, quantity: Quantity?): ReviewAddResult = maintenance.withLock {
        val supportsPack = packSupported(scope)
        items.transaction {
            if (items.currentListId() != scope) return@transaction ReviewAddResult.Unavailable
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val canonical = ItemIdentity.resolve(key, aliases)
            val active = items.items()
            if (active.any { ItemIdentity.key(it, aliases) == canonical }) return@transaction ReviewAddResult.AlreadyPresent
            val candidate = review(now, facts, active).firstOrNull { it.key == canonical }
                ?: return@transaction ReviewAddResult.Unavailable
            val gtin = candidate.gtin?.takeIf { ItemIdentity.key(candidate.name, Normalizer.normalize(candidate.name), null, aliases) != canonical }
            if (quantity != null && quantity != candidate.quantityHint) return@transaction ReviewAddResult.Unavailable
            val row = NewItem(ParsedItem(candidate.name, quantity), gtin = gtin, fromSuggestion = true)
            val id = items.addAll(listOf(row), reuse = true, includeChecked = supportsPack).single()
            ReviewAddResult.Added(requireNotNull(items.items().first { it.id == id }.version))
        }
    }

    override suspend fun undoReviewed(version: ItemVersion): Boolean = maintenance.withLock {
        items.transaction {
            if (items.currentListId() != version.list) return@transaction false
            val current = items.items().firstOrNull { it.id.value == version.id } ?: return@transaction false
            if (current.version != version) return@transaction false
            items.delete(current.id, version)
            items.items().none { it.id == current.id }
        }
    }

    override suspend fun muteReviewed(key: String, scope: String, now: Long): Boolean = maintenance.withLock {
        items.transaction {
            if (items.currentListId() != scope) return@transaction false
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val canonical = ItemIdentity.resolve(key, aliases)
            // A newly enabled repeat rule must never be stopped by a stale review card.
            if (review(now, facts, items.items()).none { it.key == canonical }) return@transaction false
            val pref = ItemIdentity.preferences(facts.preferences, aliases)[canonical] ?: ItemPreference(canonical)
            history.savePreference(pref.copy(muted = true))
            true
        }
    }
    override suspend fun addAgain(rows: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String): Int = reuseRows(rows, scope, false)
    override suspend fun addPack(items: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String): Int {
        check(packSupported(scope))
        return reuseRows(items, scope, true)
    }
    private suspend fun reuseRows(rows: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String, includeChecked: Boolean): Int = maintenance.withLock {
        items.transaction {
            require(items.currentListId() == scope)
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val active = items.items().filter { includeChecked || !it.checked }.map { ItemIdentity.key(it, aliases) }.toMutableSet()
            val fresh = rows.mapNotNull { row ->
                row.validate()
                val gtin = row.gtin?.let(Gtin::parse)
                val key = ItemIdentity.key(row.name, Normalizer.normalize(row.name), gtin, aliases)
                if (active.add(key)) NewItem(ParsedItem(row.name, row.quantity, row.note), gtin = gtin, store = row.store, category = if (includeChecked) row.category else null) else null
            }
            val added = items.addAll(fresh, reuse = true, includeChecked = includeChecked).size
            added
        }
    }

    override fun prepareNames(history: HistorySnapshot, active: List<Item>) = similar.prepare(history, active)
    override fun repeatOffers(active: List<Item>, history: HistorySnapshot) = offers.offers(active, history)

    override suspend fun setRepeat(offer: RepeatOffer) {
        require(offer.days > 0)
        maintenance.withLock { items.transaction {
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val key = ItemIdentity.resolve(offer.key, aliases)
            val pref = ItemIdentity.preferences(facts.preferences, aliases)[key]?.copy(key = key) ?: ItemPreference(key)
            history.savePreference(pref.copy(repeatEveryDays = offer.days, muted = false, snoozedUntil = null), offer.version)
        } }
    }

    override suspend fun acceptQuantityHint(id: ItemId, quantity: Quantity, version: ItemVersion?) = maintenance.withLock {
        items.transaction {
            // A reviewed version must reach the reducer even when a partner supplied a quantity:
            // it preserves that newer value and records the rejected choice for recovery.
            if (version != null || items.items().any { it.id == id && it.quantity == null }) items.setQuantity(id, quantity, version)
        }
    }
    override suspend fun matchCaptures(choices: List<CaptureMatchChoice>, remember: Boolean): List<Item>? = maintenance.withLock {
        val requests = choices.map { choice ->
            val version = choice.incoming.version ?: return@withLock null
            io.theficos.usuals.data.local.CaptureNameChoice(version, choice.usual.key, choice.usual.name)
        }
        items.matchCaptures(requests, remember)
    }

    override suspend fun muteSuggestion(key: String, scope: String) {
        maintenance.withLock { items.transaction {
            require(items.currentListId() == scope)
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val canonical = ItemIdentity.resolve(key, aliases)
            if (ranker.memories(facts).none { it.key == canonical }) return@transaction
            // Keep an aliased rule's stored key so this local choice never creates a shared rule.
            val pref = ItemIdentity.preferences(facts.preferences, aliases)[canonical]
                ?: ItemPreference(canonical)
            history.savePreference(pref.copy(muted = true))
        } }
    }

    override fun present(items: List<Item>, history: HistorySnapshot): Map<ItemId, ItemPresentation> {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val preferences = ItemIdentity.preferences(history.preferences, aliases)
        val hints by lazy {
            val list = items.firstOrNull()?.version?.list.orEmpty()
            corrections.hints(correctionScope(list), preferences.mapValues { it.value.category })
        }
        // Grouped once for the whole list: a per-row scan of history is items x purchases.
        val bought by lazy { history.purchases.groupBy { ItemIdentity.purchaseKey(it, aliases) } }
        return items.associate { item ->
            val key = ItemIdentity.key(item, aliases)
            val pref = preferences[key]
            val category = categories.classify(item.name, pref?.category)
            item.id to ItemPresentation(category,
                Category.entries.firstOrNull { it.name == pref?.category }, pref?.repeatEveryDays,
                if (item.quantity == null) quantities.hint(bought[key].orEmpty()) else null,
                repeatDetails(item.version?.list.orEmpty(), key) != null,
                if (category == Category.OTHER && pref?.category == null) hints.suggest(key) else null)
        }
    }

    /** The last history's memories: every keystroke looks them up against the same snapshot. */
    @Volatile private var remembered: Pair<HistorySnapshot, List<ItemMemory>>? = null

    override fun autocomplete(query: String, history: HistorySnapshot, active: List<Item>): List<ItemMemory> {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val memories = remembered?.takeIf { it.first === history }?.second
            ?: ranker.memories(history).also { remembered = history to it }
        val muted = ItemIdentity.preferences(history.preferences, aliases).filterValues { it.muted }.keys
        return ranker.autocomplete(query, memories, active.filterNot { it.checked }.map { ItemIdentity.key(it, aliases) }.toSet() + muted)
    }

    override suspend fun maintainRepeats(now: Long, observed: List<Item>, history: HistorySnapshot) {
        if (repeats.due(now, history, observed).isEmpty()) return
        maintenance.withLock { items.transaction { addRepeats(now) } }
    }

    private suspend fun addRepeats(now: Long) {
        val before = items.items().map { it.id }.toSet()
        val scope = items.currentListId()
        val aliases = history.snapshot().aliases.associate { it.fromKey to it.toKey }
        items.addRepeats(repeats.due(now, history.snapshot(), items.items()).map { it.key to it.name }, now)
        for (row in items.items().filter { it.id !in before && it.fromSuggestion }) {
            val details = repeatDetails(scope, ItemIdentity.key(row, aliases)) ?: continue
            items.edit(row.id, row.name, details.quantity, emptyList(), details.store, row.version, details.note)
        }
    }

    override suspend fun finish(onlyIds: Set<ItemId>?) = finishPinned(onlyIds, null)
    override suspend fun finishVersions(versions: List<ItemVersion>, onlyIds: Set<ItemId>?) = finishPinned(onlyIds, versions)
    private suspend fun finishPinned(onlyIds: Set<ItemId>?, versions: List<ItemVersion>?): FinishedTrip? = maintenance.withLock {
        items.transaction {
            val result = history.finish(onlyIds, versions) ?: return@transaction null
            addRepeats(result.trip.closedAt)
            result
        }
    }

    override suspend fun undo(tripId: String): Boolean = maintenance.withLock { history.undo(tripId) }

    override suspend fun edit(value: ItemEdit): Boolean = maintenance.withLock {
        items.transaction {
            require(value.name.any { it.isLetterOrDigit() })
            require(value.quantity?.amount?.let { it.isFinite() && it >= 0 } != false)
            require(value.repeatEveryDays == null || value.repeatEveryDays > 0)
            require(value.store == null || value.store.length <= 80)
            require(value.note == null || value.note.length <= ItemEdit.MAX_NOTE)
            val original = items.find(value.id) ?: return@transaction false
            val facts = history.snapshot()
            val aliases = facts.aliases.associate { it.fromKey to it.toKey }
            val name = value.name.trim()
            val identity = items.editIdentity(original, name, aliases, value.version) ?: return@transaction false
            val (oldKey, newKey) = identity
            if (oldKey != identity.current) {
                // A concurrent rename can still merge a quantity, note or store edit. Never move or save its rules.
                if (value.changeCategory || value.changeRepeat || value.changeRepeatDetails || oldKey != newKey) return@transaction false
                return@transaction items.edit(value.id, name, value.quantity, emptyList(), value.store, value.version, value.note)
            }
            val effective = ItemIdentity.preferences(facts.preferences, aliases)
            val old = effective[oldKey]?.copy(key = oldKey) ?: ItemPreference(oldKey)
            val base = effective[newKey]?.copy(key = newKey) ?: old.copy(key = newKey)
            val repeat = if (value.changeRepeat) value.repeatEveryDays else base.repeatEveryDays
            val preference = base.copy(category = if (value.changeCategory) value.category?.name else base.category, repeatEveryDays = repeat,
                muted = if (value.changeRepeat && repeat != null) false else base.muted,
                snoozedUntil = if (value.changeRepeat && repeat != null) null else base.snoozedUntil)
            val updates = if (oldKey != newKey && old.repeatEveryDays != null) {
                listOf(old.copy(repeatEveryDays = null), preference)
            } else listOf(preference)
            val saved = items.edit(value.id, name, value.quantity, updates, value.store, value.version, value.note)
            if (saved) {
                val scope = items.currentListId()
                if (value.changeCategory) corrections.record(correctionScope(scope), newKey, value.category)
                if (oldKey != newKey) saveRepeatDetails(scope, oldKey, null)
                saveRepeatDetails(scope, newKey, if (repeat != null && value.useRepeatDetails) RepeatDetails(value.quantity, value.store, value.note) else null)
            }
            saved
        }
    }
}
