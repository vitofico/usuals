package io.theficos.usuals.ui.history

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** The documents a person picks. The view model works on them, so turning the phone does not stop the work. */
interface HistoryFiles {
    /** Holds unfinished copies only. */
    val temporary: File
    fun read(uri: String): InputStream
    fun write(uri: String): OutputStream
}

object NoHistoryFiles : HistoryFiles {
    override val temporary: File get() = throw java.io.IOException()
    override fun read(uri: String): InputStream = throw java.io.IOException()
    override fun write(uri: String): OutputStream = throw java.io.IOException()
}
