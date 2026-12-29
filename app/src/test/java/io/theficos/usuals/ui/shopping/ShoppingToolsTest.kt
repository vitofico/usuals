package io.theficos.usuals.ui.shopping

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import io.theficos.usuals.smart.Category
import io.theficos.usuals.model.*

class ShoppingToolsTest {
    @Test fun emptyNamespacesAreNotKeptWhenAccountsChange() {
        var disk: String? = null
        val store = ShoppingToolsStore(read = { disk }, write = { disk = it })
        repeat(75) { store.bindPacks("account-$it") }
        assertThat(store.state.value.unavailable).isFalse()
        assertThat(store.state.value.otherPacks).isEmpty()
    }

    @Test fun `density uses tighter defaults and preserves legacy compact mode until a choice is saved`() {
        var disk = """{"version":2,"mode":true}"""
        assertThat(ShoppingToolsStore().state.value.effectiveListDensity).isEqualTo(ListDensity.SNUG)
        assertThat(ShoppingToolsStore(read = { disk }).state.value.effectiveListDensity).isEqualTo(ListDensity.ROOMY)

        disk = """{"version":2,"mode":true,"compactMode":true}"""
        val store = ShoppingToolsStore(read = { disk }, write = { disk = it })
        assertThat(store.state.value.effectiveListDensity).isEqualTo(ListDensity.DENSE)
        store.listDensity(ListDensity.STANDARD)
        val restored = ShoppingToolsStore(read = { disk }, write = { disk = it })
        assertThat(restored.state.value.effectiveListDensity).isEqualTo(ListDensity.STANDARD)
        assertThat(restored.state.value.mode).isTrue()
        restored.mode(false)
        assertThat(restored.state.value.effectiveListDensity).isEqualTo(ListDensity.STANDARD)
        restored.listDensity(null)
        val automatic = ShoppingToolsStore(read = { disk }, write = { disk = it })
        assertThat(automatic.state.value.effectiveListDensity).isEqualTo(ListDensity.SNUG)
        automatic.mode(true)
        assertThat(automatic.state.value.effectiveListDensity).isEqualTo(ListDensity.ROOMY)
    }

    @Test fun `removed spacious density loads as roomy without losing other preferences`() {
        var disk = """{"version":2,"listDensity":"SPACIOUS","keepAwake":true}"""
        val store = ShoppingToolsStore(read = { disk }, write = { disk = it })
        assertThat(store.state.value.effectiveListDensity).isEqualTo(ListDensity.ROOMY)
        assertThat(store.state.value.keepAwake).isTrue()
        store.haptics(true)
        assertThat(disk).contains(""""listDensity":"ROOMY"""")
        assertThat(disk).doesNotContain("SPACIOUS")
    }

    @Test fun `favourites already open follow canonical identity while checked items can be added again`() {
        val gtin = requireNotNull(Gtin.parse("4006381333931"))
        val preferences = PortableShoppingPreferences(favorites = listOf(
            SavedShoppingItem("milk", "whole milk", 2.0, "LITRE", store = "Other shop"),
            SavedShoppingItem("soap", gtin.value, gtin = gtin.value),
            SavedShoppingItem("bread", "bread"),
        ))
        val rows = listOf(
            io.theficos.usuals.ui.list.item("a", "milk", Quantity.pieces(1)).copy(store = "Market"),
            io.theficos.usuals.ui.list.item("b", "soap").copy(gtin = gtin),
            io.theficos.usuals.ui.list.item("c", "bread", checked = true),
        )
        val history = HistorySnapshot(aliases = listOf(ItemAlias("whole milk", "milk"), ItemAlias("gtin:${gtin.value}", "soap")))
        assertThat(preferences.favoritesOnList(rows, history)).containsExactly("milk", "soap")
    }

    @Test fun `favourite templates distinguish the saved barcode quantity and shop`() {
        val gtin = requireNotNull(Gtin.parse("4006381333931"))
        val favorite = SavedShoppingItem("milk", "milk", 2.0, "LITRE", gtin.value, "Market")
        assertThat(favorite.matches("milk", Quantity(2.0, MeasureUnit.LITRE), gtin, "Market")).isTrue()
        assertThat(favorite.matches("milk", Quantity(1.0, MeasureUnit.LITRE), gtin, "Market")).isFalse()
        assertThat(favorite.matches("milk", favorite.quantity, null, "Market")).isFalse()
        assertThat(favorite.matches("milk", favorite.quantity, gtin, "Other shop")).isFalse()
    }
    @Test fun `personal choices survive reload without changing household facts`() {
        var disk: String? = null
        val store = ShoppingToolsStore(write = { disk = it })
        val favorite = SavedShoppingItem("favorite", "Milk", 2.0, "LITRE")
        store.pin(favorite); store.mode(true); store.keepAwake(true); store.haptics(true); store.emojiQuantities(true)
        store.order("market", Category.entries.reversed())
        val restored = ShoppingToolsStore(read = { disk })
        assertThat(restored.state.value).isEqualTo(store.state.value)
        assertThat(restored.state.value.emojiQuantities).isTrue()
        assertThat(restored.state.value.portable.categoryOrder("market").first()).isEqualTo(Category.OTHER)
        assertThat(restored.state.value.portable.categoryOrder("other")).isEqualTo(Category.entries)
        assertThat(restored.state.value.portable.categoryOrder("Market ").first()).isEqualTo(Category.OTHER)
    }
    @Test fun `two quick taps move an aisle two places`() {
        val store = ShoppingToolsStore()
        val moved = Category.entries[2]
        repeat(2) { store.moveCategory("market", moved, up = true) }
        assertThat(store.state.value.portable.categoryOrder("market").take(3)).containsExactly(moved, Category.entries[0], Category.entries[1]).inOrder()
        store.moveCategory("market", moved, up = true)
        assertThat(store.state.value.portable.categoryOrder("market").first()).isEqualTo(moved)
        store.moveCategory("Market ", moved, up = false)
        assertThat(store.state.value.portable.categoryOrder("market")[1]).isEqualTo(moved)
    }
    @Test fun `deferrals survive restart are scoped and expire only on a new trip`() {
        var disk: String? = null
        val store = ShoppingToolsStore(write = { disk = it })
        store.defer("home", "milk", "capture", setOf("old"))
        store.defer("work", "milk", "other-capture", emptySet())
        val restored = ShoppingToolsStore(read = { disk }, write = { disk = it })
        restored.releaseAfterShop("home", setOf("old"))
        assertThat(restored.state.value.deferred.getValue("home").rows).containsEntry("milk", "capture")
        restored.releaseAfterShop("home", setOf("old", "new"))
        assertThat(restored.state.value.deferred).doesNotContainKey("home")
        assertThat(restored.state.value.deferred).containsKey("work")
        assertThat(restored.state.value.portable.favorites).isEmpty()
    }
    @Test fun `failed persistence and malformed or future settings cannot overwrite saved preferences`() {
        val broken = ShoppingToolsStore(read = { "not json" }, write = { error("must not write") })
        assertThat(broken.state.value.unavailable).isTrue()
        assertThrows(IllegalStateException::class.java) { broken.mode(true) }
        val future = ShoppingToolsStore(read = { """{"version":3}""" })
        assertThat(future.state.value.unavailable).isTrue()
        val store = ShoppingToolsStore(write = { error("disk") })
        assertThrows(IllegalStateException::class.java) { store.mode(true) }
        assertThat(store.state.value.mode).isFalse()
    }
    @Test fun `portable import is idempotent preserves existing layouts and rejects conflicting ids`() {
        val store = ShoppingToolsStore()
        store.order("market", listOf(Category.FISH))
        val source = PortableShoppingPreferences(listOf(SavedShoppingItem("id", "Milk")), mapOf("market" to listOf("PRODUCE")))
        store.importPortable(source); store.importPortable(source)
        assertThat(store.state.value.portable.favorites).hasSize(1)
        assertThat(store.state.value.portable.orders.getValue("market")).containsExactly("FISH")
        assertThrows(IllegalArgumentException::class.java) { store.importPortable(source.copy(favorites = listOf(SavedShoppingItem("id", "Bread")))) }
        assertThrows(IllegalArgumentException::class.java) { store.pin(SavedShoppingItem("bad", "Milk", Double.NaN, "LITRE")) }
        assertThat(store.state.value.portable.favorites).hasSize(1)
    }
    @Test fun `version one migrates and account packs remain isolated across restart and import`() {
        var disk: String? = """{"version":1,"portable":{"favorites":[{"id":"fav","name":"Milk"}]}}"""
        val store = ShoppingToolsStore(read = { disk }, write = { disk = it })
        val pack = OccasionPack("picnic", "Picnic", listOf(SavedShoppingItem("bread", "Bread", 2.0, "PIECE", note = "wholemeal", category = Category.entries.first().name, store = "Market")))
        store.savePack(pack)
        store.bindPacks("server-a:alice")
        assertThat(store.state.value.portable.packs).isEmpty()
        store.importPortable(PortableShoppingPreferences(packs = listOf(pack.copy(name = "Visitors"))))
        store.bindPacks("server-b:alice")
        assertThat(store.state.value.portable.packs).isEmpty()
        val restored = ShoppingToolsStore(read = { disk }, write = { disk = it })
        restored.bindPacks("server-a:alice")
        assertThat(restored.state.value.portable.packs.single().name).isEqualTo("Visitors")
        restored.bindPacks(null)
        assertThat(restored.state.value.portable.packs).containsExactly(pack)
        restored.importPortable(PortableShoppingPreferences(packs = listOf(pack)))
        assertThat(restored.state.value.portable.packs).hasSize(1)
        assertThat(restored.state.value.portable.favorites.single().name).isEqualTo("Milk")
        assertThat(restored.state.value.version).isEqualTo(2)
    }
    @Test fun `portable merge previews without a write and keeps the existing store order`() {
        var writes = 0
        val tools = ShoppingToolsStore(write = { writes++ })
        val local = PortableShoppingPreferences(orders = mapOf("Corner" to listOf("DAIRY")))
        tools.importPortable(local)
        val incoming = PortableShoppingPreferences(orders = mapOf("Corner" to listOf("BAKERY")),
            packs = listOf(OccasionPack("a", "Picnic")))
        tools.validateImport(incoming)
        assertThat(writes).isEqualTo(1)
        repeat(2) { tools.importPortable(incoming) }
        assertThat(writes).isEqualTo(2)
        assertThat(tools.state.value.portable.orders).isEqualTo(local.orders)
        assertThat(tools.state.value.portable.packs).isEqualTo(incoming.packs)
    }

    @Test fun `pack failures preserve saved templates and invalid imports never replace them`() {
        val pack = OccasionPack("picnic", "Picnic", listOf(SavedShoppingItem("bread", "Bread")))
        val store = ShoppingToolsStore()
        store.savePack(pack)
        assertThrows(IllegalArgumentException::class.java) { store.savePack(pack.copy(name = " ")) }
        assertThrows(IllegalArgumentException::class.java) { store.importPortable(PortableShoppingPreferences(packs = listOf(pack.copy(name = "Changed")))) }
        assertThrows(IllegalArgumentException::class.java) { store.savePack(pack.copy(items = List(201) { SavedShoppingItem("row$it", "Bread") })) }
        assertThrows(IllegalArgumentException::class.java) { store.savePack(pack.copy(items = listOf(SavedShoppingItem("bad", "Bread", 1.0, "invented")))) }
        assertThat(store.state.value.portable.packs).containsExactly(pack)
        store.deletePack(pack.id)
        assertThat(store.state.value.portable.packs).isEmpty()
    }

    @Test fun `import preflight includes retained account bounds before any facts are imported`() {
        val store = ShoppingToolsStore()
        repeat(100) { store.savePack(OccasionPack("pack$it", "Pack $it")) }
        store.bindPacks("other-server:alice")
        assertThrows(IllegalArgumentException::class.java) {
            store.validateImport(PortableShoppingPreferences(packs = listOf(OccasionPack("new", "New"))))
        }
        assertThat(store.state.value.portable.packs).isEmpty()
        store.bindPacks(null)
        assertThat(store.state.value.portable.packs).hasSize(100)
    }

    @Test fun `starting over keeps the unreadable text aside and the packs with the account in use`() {
        var stored = "{damaged"
        var aside: String? = null
        val store = ShoppingToolsStore(read = { stored }, write = { stored = it }, setAside = { aside = it })
        store.bindPacks("server:alice")
        store.startOver()
        assertThat(aside).isEqualTo("{damaged")
        assertThat(store.state.value.unavailable).isFalse()
        store.savePack(OccasionPack("picnic", "Picnic"))
        store.startOver()
        val restarted = ShoppingToolsStore(read = { stored }).apply { bindPacks("server:alice") }
        assertThat(restarted.state.value.portable.packs.single().name).isEqualTo("Picnic")
    }

    @Test fun `a pack is measured against every account on the device and not against itself`() {
        val pack = OccasionPack("a", "A", List(200) { SavedShoppingItem("row$it", "Bread") })
        val others = List(9) { pack.copy(id = "b$it") }
        val full = ShoppingPreferences(portable = PortableShoppingPreferences(packs = listOf(pack)), otherPacks = mapOf("other" to others))
        assertThat(full.limitFor(pack.copy(name = "Renamed"))).isNull()
        assertThat(full.limitFor(OccasionPack("c", "C", listOf(SavedShoppingItem("row", "Bread"))))).isEqualTo(PackLimit.ITEMS)
        val many = ShoppingPreferences(otherPacks = mapOf("other" to List(100) { OccasionPack("p$it", "P") }))
        assertThat(many.limitFor(OccasionPack("c", "C"))).isEqualTo(PackLimit.PACKS)
    }
}
