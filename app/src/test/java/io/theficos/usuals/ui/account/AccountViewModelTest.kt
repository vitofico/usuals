package io.theficos.usuals.ui.account

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.sync.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    private val worker = StandardTestDispatcher()
    private val state = object : SyncStateStore {
        var saved = ClientState()
        override fun read() = saved
        override fun update(change: (ClientState) -> ClientState) = change(saved).also { saved = it }
    }
    private val connection = ConnectionClient(state, object : RelayTransport {
        override suspend fun request(origin: String, method: String, path: String, body: ByteArray?, token: String?, maxResponse: Int): WireResponse = error("unexpected request")
    })
    private val session = object : AccountSession {
        var approvals = 0
        var cancellations = 0
        var retries = 0
        var discards = 0
        override suspend fun expired() = false
        override suspend fun name() = "Alice"
        override fun needsUploadApproval() = state.read().requiresUploadApproval
        override suspend fun uploadSummary() = UploadSummary(7, 3)
        override suspend fun receiptPhotos() = 4
        override suspend fun connected() { approvals++; state.update { it.copy(requiresUploadApproval = false) } }
        override suspend fun cancelUpload() { cancellations++; state.saved = ClientState() }
        override suspend fun retryChange(list: String, id: String, name: String?) { retries++ }
        override suspend fun discardChange(list: String, id: String) { discards++ }
        override suspend fun signOut(force: Boolean) = if (force) 0 else 2
    }
    @Before fun prepare() {
        Dispatchers.setMain(worker)
        state.saved = ClientState(ServerConnection("https://usuals.example.org", InstanceInfo(name = "Usuals",
            server = ServerInfo(Wire.hash(byteArrayOf(1)), Wire.hash(byteArrayOf(2))), accounts = true, ai = false), "alice", "token", Long.MAX_VALUE),
            requiresUploadApproval = true)
    }
    @After fun reset() = Dispatchers.resetMain()

    @Test fun restoredGrantShowsAllListAndArchiveCountsBeforeItActivates() = runTest(worker) {
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        assertThat(vm.state.value.uploadReview).isEqualTo(UploadSummary(7, 3))
        assertThat(vm.state.value.connection?.userId).isEqualTo("alice")
        assertThat(session.approvals).isEqualTo(0)
        vm.approveUpload(); advanceUntilIdle()
        assertThat(session.approvals).isEqualTo(1)
        assertThat(vm.state.value.uploadReview).isNull()
        assertThat(vm.state.value.done).isTrue()
    }

    @Test fun backingOutRevokesTheUnusedGrantWithoutForgettingLocalLists() = runTest(worker) {
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        vm.cancelUpload(); advanceUntilIdle()
        assertThat(session.cancellations).isEqualTo(1)
        assertThat(session.approvals).isEqualTo(0)
        assertThat(vm.state.value.connection).isNull()
        assertThat(vm.state.value.uploadReview).isNull()
    }

    @Test fun signOutReviewCountsPhotosBeforeShowingTheDestructiveAction() = runTest(worker) {
        val vm = AccountViewModel(connection, session, worker)
        vm.prepareSignOut(); advanceUntilIdle()
        assertThat(vm.state.value.receiptPhotos).isEqualTo(4)
        assertThat(vm.state.value.signOutReview).isTrue()
        vm.keepSignedIn()
        assertThat(vm.state.value.signOutReview).isFalse()
        vm.signOut(false); advanceUntilIdle()
        assertThat(vm.state.value.unsent).isEqualTo(2)
        vm.keepSignedIn()
        assertThat(vm.state.value.unsent).isNull()
    }

    @Test fun recoveryActionsReachTheSessionAndReload() = runTest(worker) {
        val vm = AccountViewModel(connection, session, worker)
        val failed = FailedChange("home", "id", "Home", "Bread", true)
        vm.retryChange(failed, "Wholegrain bread"); advanceUntilIdle()
        vm.discardChange(failed); advanceUntilIdle()
        assertThat(session.retries).isEqualTo(1)
        assertThat(session.discards).isEqualTo(1)
    }
}
