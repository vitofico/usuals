package io.theficos.usuals.di

import android.content.Context
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity
import org.json.JSONObject

/** Personal choices are scoped by list and never become a shared repeat rule. */
class PreferenceRecipeChoices(context: Context) {
    private val preferences = context.getSharedPreferences("personal_recipe_choices", Context.MODE_PRIVATE)
    fun clear() { check(preferences.edit().clear().commit()) }
    fun remap(source: String, destination: String) {
        require(source != destination)
        val changes = preferences.edit()
        for ((key, value) in preferences.all) {
            val mapped = when {
                key == "pantry:$source" -> "pantry:$destination"
                key.startsWith("repeat:$source:") -> "repeat:$destination:" + key.removePrefix("repeat:$source:")
                else -> continue
            }
            if (!preferences.contains(mapped)) changes.putString(mapped, value as String)
        }
        check(changes.commit())
    }
    /** Call only after the list copy transaction commits; copying itself is retry-safe. */
    fun finishRemap(source: String) {
        val changes = preferences.edit()
        for (key in preferences.all.keys) if (key == "pantry:$source" || key.startsWith("repeat:$source:")) changes.remove(key)
        check(changes.commit())
    }
    fun pantry(scope: String): Map<String, Boolean> {
        val data = JSONObject(preferences.getString("pantry:$scope", "{}") ?: "{}")
        return data.keys().asSequence().associateWith { data.getBoolean(it) }
    }
    fun pantry(scope: String, key: String, keep: Boolean) {
        val data = JSONObject(pantry(scope)).put(key, keep)
        check(preferences.edit().putString("pantry:$scope", data.toString()).commit())
    }
    fun repeat(scope: String, key: String): RepeatDetails? = preferences.getString("repeat:$scope:$key", null)?.let { raw ->
        val data = JSONObject(raw)
        RepeatDetails(if (data.has("amount")) Quantity(data.getDouble("amount"), MeasureUnit.valueOf(data.getString("unit"))) else null,
            data.optString("store").ifBlank { null }, data.optString("note").ifBlank { null })
    }
    fun repeat(scope: String, key: String, value: RepeatDetails?) {
        val edit = preferences.edit()
        if (value == null) edit.remove("repeat:$scope:$key") else {
            val data = JSONObject()
            value.quantity?.let { data.put("amount", it.amount).put("unit", it.unit.name) }
            value.store?.let { data.put("store", it) }; value.note?.let { data.put("note", it) }
            edit.putString("repeat:$scope:$key", data.toString())
        }
        check(edit.commit())
    }
}

data class RepeatDetails(val quantity: Quantity?, val store: String?, val note: String?)
