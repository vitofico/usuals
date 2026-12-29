package io.theficos.usuals.sync

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Test

class RepeatAndConflictRegressionTest {
    private val reducer = Reducer()
    private fun repeated(): Projection {
        val state = Projection(
            aliases = mapOf("leche" to "milk"),
            purchases = mapOf("purchase" to buildJsonObject {
                put("key", "leche"); put("id", "purchase"); put("name", "Milk"); put("boughtAt", 1); put("tripId", "trip")
            }),
            rules = mapOf("leche" to buildJsonObject { put("revision", "r"); put("everyDays", 1) }),
            closes = mapOf("closed" to Close("trip", listOf("purchase"))),
            seen = mapOf("closed" to Intent("closed", "home", "finish", buildJsonObject {})),
        )
        val intent = Intent("repeat", "home", "repeat", buildJsonObject {
            put("key", "milk"); put("ruleRevision", "r"); put("enablingPurchase", "purchase")
            put("proposedId", "row"); put("asOf", 86_400_001L)
            put("occurrence", Reducer.occurrenceId("home", "milk", "r", "purchase"))
            put("quantity", "1.0"); put("unit", "LITRE"); put("note", "cold"); put("store", "market")
        })
        val result = reducer.apply(state, intent)
        assertThat(result.outcome).isEqualTo(Outcome.APPLIED)
        return result.projection
    }

    private fun undo(state: Projection) = reducer.apply(state, Intent("undo", "home", "undo", buildJsonObject {
        put("finishId", "closed"); put("tripId", "trip")
    })).projection

    @Test fun aliasedRuleAndPurchaseCreateAnUndoableRepeatWithDefaults() {
        val state = repeated()
        val row = state.rows.getValue("row")
        assertThat(row.facts.text("store")).isEqualTo("market")
        assertThat(row.facts.text("note")).isEqualTo("cold")
        assertThat(row.automaticUnchanged).isTrue()
        assertThat(undo(state).tombstones).containsKey("row")
        val cleared = state.copy(preferences = mapOf("milk" to buildJsonObject { put("repeatEveryDays", JsonNull) }))
        assertThat(cleared.repeatRuleFor("milk")).isNull()
    }

    @Test fun anAliasIsRefusedOnlyForTheRowsItWouldJoin() {
        fun row(id: String, key: String) = id to Row(id, buildJsonObject { put("key", key); put("name", key); put("checked", false) }, emptyMap(), id)
        fun alias(state: Projection, from: String, to: String) = reducer.apply(state, Intent("alias", "home", "alias", buildJsonObject {
            put("expected", JsonNull); putJsonObject("delta") { put(from, to) }
        })).outcome
        val duplicated = Projection(rows = mapOf(row("a", "milk"), row("b", "milk"), row("c", "bread"), row("d", "gtin:bread")))
        assertThat(alias(duplicated, "gtin:eggs", "eggs")).isEqualTo(Outcome.APPLIED)
        assertThat(alias(duplicated, "gtin:bread", "loaf")).isEqualTo(Outcome.APPLIED)
        assertThat(alias(duplicated, "milk", "leche")).isEqualTo(Outcome.APPLIED)
        assertThat(alias(duplicated, "gtin:bread", "bread")).isEqualTo(Outcome.CONFLICT)
        assertThat(alias(duplicated, "bread", "milk")).isEqualTo(Outcome.CONFLICT)
        // Moving a barcode to another name frees the row from its old one and joins it to the new one.
        val remembered = duplicated.copy(aliases = mapOf("gtin:bread" to "rolls"))
        assertThat(alias(remembered, "gtin:bread", "buns")).isEqualTo(Outcome.APPLIED)
        assertThat(alias(remembered, "gtin:bread", "bread")).isEqualTo(Outcome.CONFLICT)
    }

    @Test fun mergedManualAmountSurvivesUndo() {
        val result = reducer.apply(repeated(), Intent("manual", "home", "capture", buildJsonObject {
            put("proposedId", "manual"); put("key", "milk"); put("name", "Milk")
            put("quantity", "2.0"); put("unit", "LITRE")
        }))
        assertThat(result.outcome).isEqualTo(Outcome.MERGED)
        val state = undo(result.projection)
        assertThat(state.rows.getValue("row").facts.text("quantity")).isEqualTo("3.0")
        assertThat(state.tombstones).doesNotContainKey("row")
    }

    @Test fun checkoutRetainsEveryRejectedCandidate() {
        val result = reducer.apply(Projection(), Intent("close", "home", "finish", buildJsonObject {
            put("tripId", "trip")
            putJsonArray("rows") {
                for (id in listOf("first", "second")) addJsonObject { put("id", id); putJsonObject("facts") { put("name", id) } }
            }
        }))
        assertThat(result.outcome).isEqualTo(Outcome.CONFLICT)
        val conflict = result.projection.conflicts.getValue("close")
        assertThat(conflict.incoming.getValue("rows").jsonArray.map { it.jsonObject.text("id") })
            .containsExactly("first", "second").inOrder()
        assertThat(conflict.current.getValue("rows").jsonArray.size).isEqualTo(2)
    }
}
