package io.theficos.usuals

import android.content.pm.ApplicationInfo
import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import io.theficos.usuals.di.ServiceLocator
import io.theficos.usuals.model.Item
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.sync.ConnectCode
import io.theficos.usuals.ui.list.CapturedDraft
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URI

/** Opt-in private-file bridge to the disposable browser fixture, using the ordinary Android graph. */
class CrossClientSyncDeviceTest {
    private var targetList: String? = null
    private var lastTrip: String? = null
    private var finishedCount = 0
    private var lastSync = "NONE"
    private var ownedAttempt = false

    @Test fun syntheticBrowserAndPhoneConverge(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("crossClient") == "synthetic")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "io.theficos.usuals.debug") { "An isolated debug installation is required" }
        check(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        ServiceLocator.reset()
        ServiceLocator.init(context)
        val commands = File(context.filesDir, "cross-client-command.json")
        val state = AtomicFile(File(context.filesDir, "cross-client-state.json"))
        var step = 0
        try {
            // Refuse to replace an existing debug account or shopping data. The host owns its emulator.
            check(ServiceLocator.connectionClient.current() == null && ServiceLocator.connectionClient.pending() == null) { "A fresh debug fixture is required" }
            check(ServiceLocator.listRepository.all().all { ServiceLocator.replica.unused(it) }) { "A fresh debug fixture is required" }
            commands.delete()
            publish(state, buildJsonObject { put("step", 0); put("status", "ready"); put("protocol", 1) })
            withTimeout(10 * 60_000L) {
                while (true) {
                    if (!commands.isFile) { delay(100); continue }
                    check(commands.length() in 1..8192)
                    val command = Json.parseToJsonElement(commands.readText()).jsonObject
                    val next = command.getValue("step").jsonPrimitive.int
                    if (next <= step) { commands.delete(); delay(100); continue }
                    check(next == step + 1)
                    step = next
                    check(commands.delete())
                    val action = command.getValue("action").jsonPrimitive.content
                    withTimeout(60_000) { act(action, command) }
                    publish(state, snapshot(step))
                    if (action == "stop") break
                }
            }
        } catch (_: Throwable) {
            // Never print the command, offer fragment, connection, account metadata or exception cause.
            publish(state, buildJsonObject { put("step", step); put("status", "error"); put("code", "synthetic_step_failed") })
            throw AssertionError("Synthetic cross-client step $step failed")
        } finally {
            commands.delete()
            try {
                val connection = ServiceLocator.connectionClient.current()
                if (ownedAttempt && (connection == null || isLoopback(connection.origin))) ServiceLocator.listSync.signOut(force = true)
            } catch (_: Exception) { }
            ServiceLocator.reset()
        }
    }

    private suspend fun act(action: String, command: JsonObject) {
        when (action) {
            "connect" -> {
                check(ServiceLocator.connectionClient.current() == null)
                val link = command.getValue("link").jsonPrimitive.content
                val code = ConnectCode.parse(link)
                check(isLoopback(code.origin))
                targetList = command.getValue("listId").jsonPrimitive.content.also { check(it.isNotBlank()) }
                ServiceLocator.connectionClient.begin(link)
                ownedAttempt = true
                while (ServiceLocator.connectionClient.finish() == null) delay(250)
                // The fixture starts empty and explicitly authorizes all-list upload, as the real review does.
                check(ServiceLocator.listSync.needsUploadApproval())
                ServiceLocator.listSync.connected()
                synchronize(command)
                ServiceLocator.listDirectory.select(requireNotNull(targetList))
            }
            "snapshot" -> Unit
            "add" -> {
                requireConnectedFixture()
                val name = command.getValue("name").jsonPrimitive.content
                require(name.isNotBlank() && name.length <= 100)
                ServiceLocator.itemStore.capture(listOf(CapturedDraft(ParsedItem(name), name)))
            }
            "check" -> {
                requireConnectedFixture()
                val row = row(command)
                ServiceLocator.itemStore.setChecked(row.id, command.getValue("checked").jsonPrimitive.boolean, row.version)
            }
            "sync" -> { requireConnectedFixture(); synchronize(command) }
            "finish" -> {
                requireConnectedFixture()
                val result = checkNotNull(ServiceLocator.historyStore.finish(null))
                lastTrip = result.trip.id
                finishedCount = result.count
            }
            "undo" -> {
                requireConnectedFixture()
                val trip = command["tripId"]?.jsonPrimitive?.content ?: checkNotNull(lastTrip)
                check(ServiceLocator.historyStore.undo(trip))
            }
            "expectRevoked" -> {
                requireConnectedFixture()
                val id = command["listId"]?.jsonPrimitive?.content ?: checkNotNull(targetList)
                synchronize(command)
                check(ServiceLocator.listRepository.find(id) == null)
                check(ServiceLocator.connectionClient.current() != null)
            }
            "stop" -> Unit
            else -> error("Unknown synthetic action")
        }
    }

    private suspend fun synchronize(command: JsonObject) {
        lastSync = ServiceLocator.listSync.sync().name
        command["expect"]?.jsonPrimitive?.content?.let { check(lastSync == it) }
    }
    private fun requireConnectedFixture() {
        check(ServiceLocator.connectionClient.current()?.origin?.let(::isLoopback) == true)
    }
    private suspend fun row(command: JsonObject): Item {
        val rows = ServiceLocator.itemStore.items().first()
        val id = command["id"]?.jsonPrimitive?.content
        val name = command["name"]?.jsonPrimitive?.content
        return rows.single { if (id != null) it.id.value == id else name != null && it.name == name }
    }
    private suspend fun snapshot(step: Int): JsonObject {
        val rows = ServiceLocator.itemStore.items().first()
        val history = ServiceLocator.historyStore.observe().first()
        val lists = ServiceLocator.listRepository.all()
        return buildJsonObject {
            put("step", step); put("status", "done"); put("protocol", 1)
            put("selectedListId", ServiceLocator.listRepository.selected())
            put("listPresent", lists.any { it.id == targetList })
            put("pending", ServiceLocator.replica.unsent())
            put("syncStatus", lastSync)
            put("visibleSyncStatus", ServiceLocator.listSync.status.value.name)
            lastTrip?.let { put("lastTripId", it) }
            put("finishedCount", finishedCount)
            put("lists", buildJsonArray { lists.forEach { add(buildJsonObject { put("id", it.id); put("name", it.name); put("role", it.role) }) } })
            put("rows", buildJsonArray {
                rows.forEach { row -> add(buildJsonObject {
                    put("id", row.id.value); put("name", row.name); put("checked", row.checked)
                    put("note", row.note); put("store", row.store)
                    put("quantity", row.quantity?.amount); put("unit", row.quantity?.unit?.name)
                }) }
            })
            put("trips", buildJsonArray {
                history.trips.forEach { trip -> add(buildJsonObject { put("id", trip.id); put("closedAt", trip.closedAt) }) }
            })
            put("purchases", buildJsonArray {
                history.purchases.forEach { purchase -> add(buildJsonObject {
                    put("id", purchase.id.value); put("tripId", purchase.tripId); put("name", purchase.name)
                    put("quantity", purchase.quantity?.amount); put("unit", purchase.quantity?.unit?.name)
                    put("boughtAt", purchase.boughtAt)
                }) }
            })
        }
    }
    private fun isLoopback(origin: String): Boolean = runCatching {
        val uri = URI(origin)
        uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1") && uri.port in 1024..65535 &&
            uri.userInfo == null && uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
    }.getOrDefault(false)
    private fun publish(file: AtomicFile, state: JsonObject) {
        val output = file.startWrite()
        try { output.write(state.toString().toByteArray()); file.finishWrite(output) }
        catch (failure: Exception) { file.failWrite(output); throw failure }
    }
}
