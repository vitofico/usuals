package io.theficos.usuals.ui.history

import io.theficos.usuals.data.local.ArchiveProblem
import io.theficos.usuals.data.local.ShoppingArchiveFailure
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream

class ArchivePassphraseRequired : Exception()
class ArchivePassphraseRejected : Exception()
class ArchiveProtectionLost : Exception()

/** ZIP AES-256 keeps portable protection in an established format; readable legacy JSON stays supported. */
internal object ArchiveFileCodec {
    private const val ENTRY = "usuals.json"
    fun write(text: String, output: OutputStream, password: CharArray?, cache: File) {
        val source = File.createTempFile("usuals-data-", ".json", cache)
        try { source.writeText(text); writeFile(source, output, password, cache) } finally { source.delete() }
    }
    fun writeFile(source: File, output: OutputStream, password: CharArray?, cache: File) {
        if (password == null) { source.inputStream().use { it.copyTo(output) }; return }
        require(password.size >= 8)
        val temporary = File.createTempFile("usuals-export-", ".zip", cache)
        try {
            check(temporary.delete())
            ZipFile(temporary, password).use { zip ->
                val parameters = ZipParameters().apply {
                    fileNameInZip = ENTRY
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                    setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256)
                }
                zip.addFile(source, parameters)
            }
            temporary.inputStream().use { it.copyTo(output) }
        } finally { temporary.delete() }
    }
    fun read(input: InputStream, password: CharArray?, cache: File): String {
        val source = PushbackInputStream(input, 2)
        val first = source.read(); val second = source.read()
        if (second >= 0) source.unread(second)
        if (first >= 0) source.unread(first)
        if (first != 'P'.code || second != 'K'.code) return readShoppingArchive(source)
        if (password == null) throw ArchivePassphraseRequired()
        val temporary = File.createTempFile("usuals-import-", ".zip", cache)
        try {
            temporary.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > HistoryStore.MAX_ARCHIVE_BYTES + 1024 * 1024) throw ShoppingArchiveFailure(ArchiveProblem.SIZE)
                    output.write(buffer, 0, count)
                }
            }
            try {
                ZipFile(temporary, password).use { zip ->
                    val entries = zip.fileHeaders
                    require(entries.size == 1 && entries.single().fileName == ENTRY && !entries.single().isDirectory)
                    val entry = entries.single()
                    if (entry.uncompressedSize > HistoryStore.MAX_ARCHIVE_BYTES) throw ShoppingArchiveFailure(ArchiveProblem.SIZE)
                    return zip.getInputStream(entry).use(::readShoppingArchive)
                }
            } catch (failure: net.lingala.zip4j.exception.ZipException) {
                if (failure.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) throw ArchivePassphraseRejected()
                throw ShoppingArchiveFailure(ArchiveProblem.INVALID)
            }
        } finally { temporary.delete() }
    }
}
