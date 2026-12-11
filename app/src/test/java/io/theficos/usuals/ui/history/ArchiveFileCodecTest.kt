package io.theficos.usuals.ui.history

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class ArchiveFileCodecTest {
    @Test fun `protected ZIP round trips and rejects a wrong passphrase while legacy JSON stays readable`() {
        val directory = Files.createTempDirectory("usuals-archive-test").toFile()
        try {
            val text = "{\"formatVersion\":4,\"privateName\":\"household-shopping\"}"
            val output = ByteArrayOutputStream()
            ArchiveFileCodec.write(text, output, "long passphrase".toCharArray(), directory)
            assertThat(output.toString(Charsets.ISO_8859_1.name())).doesNotContain("household-shopping")
            assertThat(ArchiveFileCodec.read(ByteArrayInputStream(output.toByteArray()), "long passphrase".toCharArray(), directory)).isEqualTo(text)
            var rejected = false
            try { ArchiveFileCodec.read(ByteArrayInputStream(output.toByteArray()), "wrong password".toCharArray(), directory) }
            catch (_: ArchivePassphraseRejected) { rejected = true }
            assertThat(rejected).isTrue()
            assertThat(ArchiveFileCodec.read(ByteArrayInputStream(text.toByteArray()), null, directory)).isEqualTo(text)
            assertThat(directory.listFiles()).isEmpty()
        } finally { directory.deleteRecursively() }
    }

    @Test fun `a failed destination write reports failure and cleans staged encryption files`() {
        val directory = Files.createTempDirectory("usuals-archive-write").toFile()
        try {
            var failed = false
            val output = object : java.io.OutputStream() { override fun write(value: Int) { throw java.io.IOException() } }
            try { ArchiveFileCodec.write("{}", output, "long passphrase".toCharArray(), directory) } catch (_: java.io.IOException) { failed = true }
            assertThat(failed).isTrue()
            assertThat(directory.listFiles()).isEmpty()
        } finally { directory.deleteRecursively() }
    }
}
