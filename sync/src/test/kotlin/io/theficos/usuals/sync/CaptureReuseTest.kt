package io.theficos.usuals.sync

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Test

class CaptureReuseTest {
    private val reducer = Reducer()
    private fun capture(id: String, reuse: Boolean = true) = Intent(id, "home", if (reuse) "reuse" else "capture", buildJsonObject {
        put("proposedId", "row-$id"); put("key", "milk"); put("name", "Milk")
        put("quantity", "2.0"); put("unit", "LITRE"); put("normalizerVersion", 1)
    })
    @Test fun conflictingVariantPreservesBothRequestsWithoutSumming() {
        for ((key, a, b) in listOf(Triple("note", "whole", "skim"), Triple("store", "Market", "Bakery"),
            Triple("gtin", "4006381333931", "3017620422003"))) {
            fun variant(id: String, value: String) = capture(id, false).let {
                it.copy(payload = JsonObject(it.payload + (key to JsonPrimitive(value))))
            }
            val first = reducer.apply(Projection(), variant("first", a)).projection
            val command = variant("second", b)
            val conflict = reducer.apply(first, command)
            assertThat(conflict.outcome).isEqualTo(Outcome.CONFLICT)
            assertThat(conflict.projection.rows).isEqualTo(first.rows)
            assertThat(conflict.projection.conflicts.getValue("second")).isEqualTo(
                Conflict(command.payload, first.rows.getValue("row-first").facts, "variant"))
            val restored = Wire.json.decodeFromString<Projection>(SnapshotCodec.encode(conflict.projection).decodeToString())
            assertThat(reducer.apply(restored, command).outcome).isEqualTo(Outcome.NO_OP)
            val matched = reducer.apply(first, variant("match", a))
            assertThat(matched.projection.rows.getValue("row-first").facts.getValue("quantity").jsonPrimitive.content).isEqualTo("4.0")
        }
    }

    @Test fun aliasWordsDoNotOverrideSchemaChecksOnActualRecords() {
        val first = reducer.apply(Projection(), capture("first")).projection
        val edit = Intent("edit", "home", "edit", buildJsonObject {
            put("target", "row-first")
            put("changes", buildJsonObject { put("note", "skim") })
            put("expected", buildJsonObject { put("note", JsonNull) })
            put("aliasDelta", buildJsonObject { put("schema", "notebook"); put("normalizerVersion", "book") })
        })
        val result = reducer.apply(first, edit)
        assertThat(result.outcome).isEqualTo(Outcome.APPLIED)
        assertThat(result.projection.aliases["schema"]).isEqualTo("notebook")
        val future = edit.copy(payload = JsonObject(edit.payload + ("changes" to buildJsonObject { put("normalizerVersion", 2) })))
        assertThat(reducer.apply(first, future)).isEqualTo(Reduction(first, Outcome.UPGRADE_REQUIRED))
        assertThat(reducer.apply(first, edit.copy(schema = 2))).isEqualTo(Reduction(first, Outcome.UPGRADE_REQUIRED))
        val blank = edit.copy(payload = buildJsonObject {
            put("target", "row-first"); put("expected", buildJsonObject { put("name", "first") })
            put("changes", buildJsonObject { put("name", "🥛"); put("key", "") })
        })
        assertThat(reducer.apply(first, blank).outcome).isEqualTo(Outcome.REJECTED)
    }

    @Test fun concurrentAddAgainNeverChangesAnExistingQuantityOrCreatesARedirect() {
        val first = reducer.apply(Projection(), capture("first"))
        assertThat(first.outcome).isEqualTo(Outcome.APPLIED)
        val reused = reducer.apply(first.projection, capture("phone"))
        assertThat(reused.outcome).isEqualTo(Outcome.NO_OP)
        assertThat(reused.projection.rows).isEqualTo(first.projection.rows)
        assertThat(reused.projection.redirects).isEmpty()
        val restored = Wire.json.decodeFromString<Projection>(SnapshotCodec.encode(reused.projection).decodeToString())
        assertThat(reducer.apply(restored, capture("phone")).outcome).isEqualTo(Outcome.NO_OP)
        val regular = reducer.apply(reused.projection, capture("regular", false))
        assertThat(regular.outcome).isEqualTo(Outcome.MERGED)
        assertThat(regular.projection.rows.getValue("row-first").facts.getValue("quantity").jsonPrimitive.content).isEqualTo("4.0")
    }
    @Test fun checkedRowsCanBeBoughtAgainAndUnknownCommandsAreRejected() {
        val first = reducer.apply(Projection(), capture("first")).projection
        val checked = reducer.apply(first, Intent("checked", "home", "check", buildJsonObject {
            put("target", "row-first"); put("expected", buildJsonObject { put("check", "first") })
            put("checked", true); put("checkedAt", 100)
        }))
        assertThat(checked.outcome).isEqualTo(Outcome.APPLIED)
        val reused = reducer.apply(checked.projection, capture("new"))
        assertThat(reused.outcome).isEqualTo(Outcome.APPLIED)
        assertThat(reused.projection.rows).hasSize(2)
        assertThat(reducer.apply(Projection(), capture("future").copy(kind = "unknown_reuse")).outcome).isEqualTo(Outcome.REJECTED)
    }
    @Test fun undoGuardsFormerlyAbsentFieldsAgainstAConcurrentEdit() {
        val before = reducer.apply(Projection(), capture("first")).projection
        val changed = reducer.apply(before, Intent("store", "home", "edit", buildJsonObject {
            put("target", "row-first"); put("changes", buildJsonObject { put("store", "Bakery") })
            put("expected", buildJsonObject { put("store", JsonNull) })
        })).projection
        val removal = reducer.apply(changed, Intent("undo", "home", "delete", buildJsonObject {
            put("target", "row-first"); put("expected", buildJsonObject { put("lifecycle", "first"); put("store", JsonNull) })
            put("deletedAt", 200); put("updatedAt", 200)
        }))
        assertThat(removal.outcome).isEqualTo(Outcome.CONFLICT)
        assertThat(removal.projection.tombstones).isEmpty()
    }
    @Test fun packsSkipConcurrentUncheckedAndCheckedRowsAndReplayWithoutChangingFacts() {
        val first = reducer.apply(Projection(), capture("first")).projection
        val pack = capture("pack").copy(kind = "pack", payload = JsonObject(capture("pack").payload +
            mapOf("packCategory" to JsonPrimitive("PRODUCE"), "note" to JsonPrimitive("For visitors"), "store" to JsonPrimitive("Market"))))
        val skipped = reducer.apply(first, pack)
        assertThat(skipped.outcome).isEqualTo(Outcome.NO_OP)
        assertThat(skipped.projection.rows).isEqualTo(first.rows)
        assertThat(skipped.projection.preferences).isEmpty()
        val checked = reducer.apply(first, Intent("checked", "home", "check", buildJsonObject {
            put("target", "row-first"); put("expected", buildJsonObject { put("check", "first") })
            put("checked", true); put("checkedAt", 100)
        })).projection
        val checkedSkip = reducer.apply(checked, pack)
        assertThat(checkedSkip.outcome).isEqualTo(Outcome.NO_OP)
        assertThat(checkedSkip.projection.rows).isEqualTo(checked.rows)
        assertThat(reducer.apply(checkedSkip.projection, pack).outcome).isEqualTo(Outcome.NO_OP)
        val added = reducer.apply(Projection(), pack)
        assertThat(added.outcome).isEqualTo(Outcome.APPLIED)
        assertThat(added.projection.rows.values.single().facts["note"]).isEqualTo(JsonPrimitive("For visitors"))
        assertThat(added.projection.preferences.getValue("milk")["category"]).isEqualTo(JsonPrimitive("PRODUCE"))
        assertThat(reducer.apply(added.projection, pack).projection.rows).hasSize(1)
    }

}
