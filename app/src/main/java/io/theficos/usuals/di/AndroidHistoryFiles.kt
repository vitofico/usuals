package io.theficos.usuals.di

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.theficos.usuals.ui.history.HistoryFiles

class AndroidHistoryFiles(private val context: Context) : HistoryFiles {
    override val temporary get() = context.cacheDir
    override fun read(uri: String) = context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw java.io.IOException()
    override fun write(uri: String) = context.contentResolver.openOutputStream(Uri.parse(uri), "wt") ?: throw java.io.IOException()
    override fun discard(uri: String, opened: Boolean) {
        // Not every provider can delete; the failure message already says to replace an incomplete file.
        runCatching {
            val document = Uri.parse(uri)
            if (opened || context.contentResolver.openFileDescriptor(document, "r")?.use { it.statSize } == 0L)
                DocumentsContract.deleteDocument(context.contentResolver, document)
        }
    }
}
