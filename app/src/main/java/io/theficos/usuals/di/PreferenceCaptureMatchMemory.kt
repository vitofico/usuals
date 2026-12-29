package io.theficos.usuals.di

import android.content.Context
import io.theficos.usuals.ui.list.CaptureMatchMemory

class PreferenceCaptureMatchMemory(context: Context) : CaptureMatchMemory {
    private val prefs = context.applicationContext.getSharedPreferences("capture_matches", Context.MODE_PRIVATE)
    override fun declined(scope: String, from: String, to: String): Boolean =
        "$from|$to" in prefs.getStringSet(scope, emptySet()).orEmpty()

    @Synchronized override fun decline(scope: String, from: String, to: String) {
        prefs.edit().putStringSet(scope, prefs.getStringSet(scope, emptySet()).orEmpty() + "$from|$to").apply()
    }

    @Synchronized fun clear() { check(prefs.edit().clear().commit()) }

    /** The same list continues under another id. */
    @Synchronized fun remap(source: String, destination: String) {
        val declined = prefs.getStringSet(source, null) ?: return
        check(prefs.edit().putStringSet(destination, prefs.getStringSet(destination, emptySet()).orEmpty() + declined).remove(source).commit())
    }

    /** Forgets the item names of every list that is no longer on this phone. */
    @Synchronized fun retain(lists: Set<String>) {
        val gone = prefs.all.keys - lists
        if (gone.isNotEmpty()) check(prefs.edit().apply { gone.forEach(::remove) }.commit())
    }
}
