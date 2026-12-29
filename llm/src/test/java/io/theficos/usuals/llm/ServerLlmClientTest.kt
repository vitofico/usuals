package io.theficos.usuals.llm

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.theficos.usuals.sync.*
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ServerLlmClientTest {
    private class Store(private var state: ClientState) : SyncStateStore {
        override fun read() = state
        override fun update(change: (ClientState) -> ClientState) = change(state).also { state = it }
    }

    private fun client(answer: () -> WireResponse): ServerLlmClient {
        val saved = ServerConnection("https://server.example", InstanceInfo(name = "Server",
            server = ServerInfo(Wire.encode(ByteArray(32)), Wire.encode(ByteArray(32))), accounts = true, ai = true),
            "synthetic-user", "synthetic-token", Long.MAX_VALUE, aiEnabled = true)
        return ServerLlmClient(ConnectionClient(Store(ClientState(saved)), object : RelayTransport {
            override suspend fun request(origin: String, method: String, path: String, body: ByteArray?, token: String?, maxResponse: Int) = answer()
        }))
    }

    private suspend fun problem(answer: () -> WireResponse): ModelProblem =
        try { client(answer).parseUtterance("milk"); error("the call should have failed") }
        catch (failure: ModelCallException) { failure.problem }

    @Test fun `each refusal keeps its own reason, and only silence is unreachable`() = runTest {
        for ((code, status, kind) in listOf(
            Triple("ai_budget", 429, ModelProblem.Kind.BUDGET_EXHAUSTED),
            Triple("ai_monthly_budget", 429, ModelProblem.Kind.MONTHLY_BUDGET_EXHAUSTED),
            Triple("rate_limited", 429, ModelProblem.Kind.RATE_LIMITED),
            Triple("too_large", 413, ModelProblem.Kind.HTTP_ERROR),
            Triple("ai_unavailable", 503, ModelProblem.Kind.HTTP_ERROR),
            Triple("ai_credentials_unavailable", 503, ModelProblem.Kind.HTTP_ERROR),
        )) {
            val problem = problem { WireResponse(status, """{"code":"$code"}""".toByteArray()) }
            assertWithMessage(code).that(problem.kind).isEqualTo(kind)
            assertWithMessage(code).that(problem.httpCode).isEqualTo(status)
        }
        assertThat(problem { throw RelayProblem("offline") }.kind).isEqualTo(ModelProblem.Kind.UNREACHABLE)
    }

    @Test fun `a server that answers with more than fifty rows is read`() = runTest {
        val rows = (1..80).joinToString(",") { """{"name":"item $it"}""" }
        assertThat(client { WireResponse(200, """{"items":[$rows]}""".toByteArray()) }.parseUtterance("receipt")).hasSize(80)
    }
}
