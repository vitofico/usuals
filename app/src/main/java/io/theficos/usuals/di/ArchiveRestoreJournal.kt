package io.theficos.usuals.di

import android.util.AtomicFile
import io.theficos.usuals.data.local.*
import kotlinx.serialization.json.*
import java.io.File

/** An interrupted restore replays the original input; imports and photo merges are idempotent. */
class ArchiveRestoreJournal(private val directory: File) {
    private val pending get() = AtomicFile(File(directory, "pending.json"))
    fun stage(text: String, binding: String, destination: String? = null) {
        ShoppingArchiveContract.checkSize(text)
        check(directory.isDirectory || directory.mkdirs())
        check(read(binding) == null)
        val output = pending.startWrite()
        try {
            output.write(buildJsonObject { put("binding", binding); put("archive", Json.parseToJsonElement(text))
                if (destination != null) put("destination", destination) }.toString().toByteArray())
            pending.finishWrite(output)
        } catch (failure: Exception) { pending.failWrite(output); throw failure }
    }
    fun read(binding: String): String? = readEntry(binding)?.text
    internal data class Entry(val text: String, val destination: String?)
    internal fun readEntry(binding: String): Entry? {
        if (!pending.baseFile.exists() && !File(pending.baseFile.path + ".bak").exists()) return null
        val root = Json.parseToJsonElement(pending.readFully().toString(Charsets.UTF_8)).jsonObject
        if (root.getValue("binding").jsonPrimitive.content != binding) throw ShoppingArchiveFailure(ArchiveProblem.RECOVERY)
        return Entry(root.getValue("archive").toString().also(ShoppingArchiveContract::checkSize),
            root["destination"]?.jsonPrimitive?.contentOrNull)
    }
    fun clear() = pending.delete()
}
