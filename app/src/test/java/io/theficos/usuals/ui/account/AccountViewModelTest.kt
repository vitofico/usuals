package io.theficos.usuals.ui.account

import kotlinx.coroutines.CompletableDeferred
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
        var broken = false
        override fun update(change: (ClientState) -> ClientState): ClientState {
            if (broken) throw java.io.IOException()
            return change(saved).also { saved = it }
        }
    }
    private var answer: suspend (String) -> WireResponse = { error("unexpected request") }
    private var now = 1_000L
    private val connection = ConnectionClient(state, object : RelayTransport {
        override suspend fun request(origin: String, method: String, path: String, body: ByteArray?, token: String?, maxResponse: Int): WireResponse = answer("$method $origin$path")
    }, clock = { now })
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
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun retryChange(list: String, id: String, name: String?) { gate?.await(); retries++ }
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

    private fun waiting() = PendingConnection("https://usuals.example.org", state.saved.connection!!.info,
        ConnectTicket("00000000-0000-4000-8000-000000000001", Wire.encode(ByteArray(32) { 1 }), 10_000), Wire.encode(ByteArray(32) { 2 }), SyncCrypto.device())
        .also { state.saved = ClientState(connecting = it) }
    private fun refusal(status: Int, code: String): suspend (String) -> WireResponse = { WireResponse(status, "{\"code\":\"$code\"}".toByteArray()) }

    @Test fun aSignInThatRanOutSaysSoAndOffersANewStart() = runTest(worker) {
        waiting()
        val vm = AccountViewModel(connection, session, worker)
        now = 10_000
        vm.check(); advanceUntilIdle()
        assertThat(vm.state.value.connecting).isNull()
        assertThat(vm.state.value.problem).isEqualTo(AccountProblem.EXPIRED_CODE)
        assertThat(state.saved.connecting).isNull()
    }

    @Test fun aSignInTheServerForgotEndsButAnOutageKeepsItWaiting() = runTest(worker) {
        waiting()
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        answer = refusal(503, "unavailable")
        vm.check(); advanceUntilIdle()
        assertThat(vm.state.value.connecting).isNotNull()
        assertThat(vm.state.value.problem).isNull()
        answer = { WireResponse(404, "<html>proxy</html>".toByteArray()) }
        vm.check(); advanceUntilIdle()
        assertThat(vm.state.value.connecting).isNotNull()
        answer = refusal(401, "unauthenticated")
        vm.check(); advanceUntilIdle()
        assertThat(vm.state.value.connecting).isNull()
        assertThat(vm.state.value.problem).isEqualTo(AccountProblem.EXPIRED_CODE)
    }

    @Test fun aQuietCheckDoesNotUnlockTheButtonsOfARunningAction() = runTest(worker) {
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        val answered = CompletableDeferred<Unit>()
        answer = { answered.await(); refusal(503, "unavailable")(it) }
        vm.loadAi(); runCurrent()
        session.gate = CompletableDeferred()
        val failed = FailedChange("home", "id", "Home", "Bread", true)
        vm.retryChange(failed); runCurrent()
        answered.complete(Unit); runCurrent()
        assertThat(vm.state.value.busy).isTrue()
        vm.retryChange(failed); runCurrent()
        session.gate!!.complete(Unit); advanceUntilIdle()
        assertThat(session.retries).isEqualTo(1)
        assertThat(vm.state.value.busy).isFalse()
    }

    @Test fun switchingTheAiOffWorksWhileAnotherActionRuns() = runTest(worker) {
        state.saved = state.saved.copy(connection = state.saved.connection!!.copy(aiEnabled = true))
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        session.gate = CompletableDeferred()
        vm.retryChange(FailedChange("home", "id", "Home", "Bread", true)); runCurrent()
        vm.enableAi(false); runCurrent()
        assertThat(vm.state.value.connection!!.aiEnabled).isFalse()
        assertThat(vm.state.value.busy).isTrue()
        session.gate!!.complete(Unit); advanceUntilIdle()
    }

    @Test fun aStorageFailureOnCancelIsShownInsteadOfClosingTheApp() = runTest(worker) {
        waiting()
        val vm = AccountViewModel(connection, session, worker)
        vm.load(); advanceUntilIdle()
        state.broken = true
        vm.cancel(); advanceUntilIdle()
        assertThat(vm.state.value.problem).isEqualTo(AccountProblem.REFUSED)
    }

    @Test fun serverAddressesAreAcceptedAsPeopleTypeThem() {
        assertThat(typedServer("usuals.example.org")).isEqualTo("https://usuals.example.org")
        assertThat(typedServer(" Https://Usuals.Example.org/ ")).isEqualTo("https://usuals.example.org/")
        assertThat(typedServer("Localhost:8080")).isEqualTo("https://localhost:8080")
        val code = "https://Usuals.example.org/connect#1.AbC"
        assertThat(typedServer(code)).isEqualTo("https://usuals.example.org/connect#1.AbC")
        val wrapped = "usuals://connect#" + Wire.encode("https://usuals.example.org/connect#1.AbC".toByteArray())
        assertThat(typedServer(wrapped)).isEqualTo(wrapped)
        for (wrong in listOf("", "my server", "http://usuals.example.org", "https://usuals.example.org/lists")) assertThat(typedServer(wrong)).isNull()
    }

    @Test fun anAddressThatCannotWorkIsExplainedWithoutAskingTheNetwork() = runTest(worker) {
        state.saved = ClientState()
        val vm = AccountViewModel(connection, session, worker)
        vm.field("my server"); vm.signInInBrowser(); advanceUntilIdle()
        assertThat(vm.state.value.problem).isEqualTo(AccountProblem.ADDRESS)
        assertThat(vm.state.value.busy).isFalse()
    }
}
