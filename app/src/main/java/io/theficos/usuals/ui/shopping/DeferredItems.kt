package io.theficos.usuals.ui.shopping

import io.theficos.usuals.model.Item

/** A new trip expires the whole selection. A recreated item never inherits deferral. */
internal fun deferredItems(saved: DeferredShoppingRows?, trips: Iterable<String>): (Item) -> Boolean {
    val rows = saved?.rows.orEmpty().takeUnless { saved != null && trips.any { it !in saved.trips } }.orEmpty()
    return { item -> !item.checked && rows[item.id.value] == (item.version?.lifecycle ?: item.createdAt.toString()) }
}
