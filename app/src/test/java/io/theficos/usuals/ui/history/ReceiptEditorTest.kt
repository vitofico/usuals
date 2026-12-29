package io.theficos.usuals.ui.history

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.llm.ModelImage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Test
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptEditorTest {
    private class Store : ReceiptStore by NoReceiptStore {
        var reads = 0
        var saves = 0
        var gate: CompletableDeferred<String>? = null
        var savedText: String? = null
        override suspend fun photo(uri: String) = ModelImage("image/jpeg", byteArrayOf(1))
        override suspend fun read(image: ModelImage): String { reads++; return gate?.await() ?: "2 milk\nbread" }
        override suspend fun save(scope: String, trip: String?, image: ModelImage, text: String?, date: Long): String {
            saves++; savedText = text; return "shop"
        }
    }
    @Test fun changing_recipient_requires_review_and_a_second_deliberate_read() = runTest {
        var recipient = io.theficos.usuals.ui.recipe.ModelDisclosure(true, provider = "first")
        val backing = Store()
        val store = object : ReceiptStore by backing { override fun disclosure() = recipient }
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        recipient = recipient.copy(provider = "second")
        editor.read(); runCurrent()
        assertThat(backing.reads).isEqualTo(0)
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.CONNECTION_CHANGED)
        editor.read(); runCurrent()
        assertThat(backing.reads).isEqualTo(1)
    }

    @Test fun pending_preview_cannot_overwrite_a_quick_correction_or_trigger_an_upload() = runTest {
        val store = Store()
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        editor.text("milk\n".repeat(100))
        assertThat(editor.state.value!!.previewPending).isTrue()
        editor.read(); editor.save()
        editor.text("tea"); runCurrent()
        assertThat(store.reads).isEqualTo(0)
        assertThat(store.saves).isEqualTo(0)
        assertThat(editor.state.value!!.previewPending).isFalse()
        assertThat(editor.state.value!!.text).isEqualTo("tea")
        editor.text("milk\n".repeat(100))
        editor.scopeChanged("different")
        editor.open("different"); runCurrent()
        assertThat(editor.state.value!!.text).isNull()
    }

    @Test fun a_model_that_refuses_the_receipt_says_why() = runTest {
        val spent = io.theficos.usuals.llm.ModelProblem(io.theficos.usuals.llm.ModelProblem.Kind.MONTHLY_BUDGET_EXHAUSTED, 429)
        val store = object : ReceiptStore by Store() {
            override suspend fun read(image: ModelImage): String = throw io.theficos.usuals.llm.ModelCallException(spent)
        }
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        editor.read(); runCurrent()
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.MODEL)
        assertThat(editor.state.value!!.callProblem).isEqualTo(spent)
    }

    @Test fun outage_preserves_the_prepared_photo_and_requires_a_new_read() = runTest {
        var attempts = 0
        val store = object : ReceiptStore by Store() {
            override suspend fun read(image: ModelImage): String {
                attempts++
                if (attempts == 1) throw ReceiptFailure(ReceiptProblem.UNREACHABLE)
                return "tea"
            }
        }
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        val image = editor.state.value!!.image
        editor.read(); advanceUntilIdle()
        assertThat(attempts).isEqualTo(1)
        assertThat(editor.state.value!!.image).isSameInstanceAs(image)
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.UNREACHABLE)
        editor.read(); runCurrent()
        assertThat(editor.state.value!!.text).isEqualTo("tea")
    }

    @Test fun photo_stays_local_until_read_and_only_edited_lines_are_saved() = runTest {
        val store = Store()
        val saved = mutableListOf<String>()
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC"), saved = saved::add)
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        assertThat(store.reads).isEqualTo(0)
        assertThat(editor.state.value!!.image).isNotNull()
        editor.read(); runCurrent()
        assertThat(store.saves).isEqualTo(0)
        assertThat(editor.state.value!!.text).isEqualTo("2 milk\nbread")
        editor.text("1 milk"); editor.save(); editor.save(); runCurrent()
        assertThat(store.saves).isEqualTo(1)
        assertThat(store.savedText).isEqualTo("1 milk")
        assertThat(saved).containsExactly("list")
        assertThat(editor.state.value).isNull()
    }
    @Test fun switching_lists_cancels_a_read_and_cannot_replace_a_new_draft() = runTest {
        val store = Store().apply { gate = CompletableDeferred() }
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("old"); editor.photo("content://qa/receipt"); runCurrent(); editor.read(); runCurrent()
        editor.scopeChanged("new"); editor.open("new")
        store.gate!!.complete("old answer"); runCurrent()
        assertThat(editor.state.value!!.scope).isEqualTo("new")
        assertThat(editor.state.value!!.text).isNull()
        assertThat(store.saves).isEqualTo(0)
    }
    @Test fun future_date_cannot_create_purchases_and_manual_entry_needs_no_model() = runTest {
        val store = Store()
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        editor.text("milk"); editor.date("2026-10-26"); editor.save(); runCurrent()
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.DATE)
        assertThat(store.saves).isEqualTo(0)
        editor.date("2026-10-24"); editor.save(); runCurrent()
        assertThat(store.saves).isEqualTo(1)
        assertThat(store.reads).isEqualTo(0)
    }

    @Test fun a_refused_photo_says_what_is_wrong_with_it() = runTest {
        var problem = io.theficos.usuals.ui.recipe.ImportProblem.TOO_LARGE
        val store = object : ReceiptStore by Store() {
            override suspend fun photo(uri: String): ModelImage = throw io.theficos.usuals.ui.recipe.ImportFailure(problem)
        }
        val editor = ReceiptEditor(this, store, { "2026-10-25" }, ZoneId.of("UTC")) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.PHOTO_TOO_LARGE)
        problem = io.theficos.usuals.ui.recipe.ImportProblem.INVALID_IMAGE
        editor.photo("content://qa/receipt"); runCurrent()
        assertThat(editor.state.value!!.problem).isEqualTo(ReceiptProblem.PHOTO_INVALID)
    }

    @Test fun a_photo_copy_is_confirmed_until_the_photo_changes() = runTest {
        val written = java.io.ByteArrayOutputStream()
        var full = false
        val files = object : HistoryFiles by NoHistoryFiles {
            override fun write(uri: String): java.io.OutputStream = if (full) throw java.io.IOException() else written
        }
        val editor = ReceiptEditor(this, Store(), { "2026-10-25" }, ZoneId.of("UTC"), files, StandardTestDispatcher(testScheduler)) {}
        editor.open("list"); editor.photo("content://qa/receipt"); runCurrent()
        val id = editor.state.value!!.id
        editor.export(id, "content://qa/copy"); runCurrent()
        assertThat(written.toByteArray()).isEqualTo(byteArrayOf(1))
        assertThat(editor.state.value!!.exported).isTrue()
        full = true
        editor.export(id, "content://qa/copy"); runCurrent()
        assertThat(editor.state.value!!.exported).isFalse()
        assertThat(editor.state.value!!.problem).isNotNull()
        full = false
        editor.export(id, "content://qa/copy"); runCurrent()
        editor.photo("content://qa/other"); runCurrent()
        assertThat(editor.state.value!!.exported).isFalse()
    }
}
