package com.smartcampus.door.core

import com.smartcampus.door.core.audio.AssetSource
import com.smartcampus.door.core.audio.AudioPlayer
import com.smartcampus.door.core.net.LinkEvent
import com.smartcampus.door.core.net.MessageSink
import com.smartcampus.door.core.protocol.CardMenu
import com.smartcampus.door.core.protocol.CtosHelp
import com.smartcampus.door.core.protocol.CtosKinds
import com.smartcampus.door.core.protocol.CtosPlace
import com.smartcampus.door.core.protocol.ServerMessage
import com.smartcampus.door.core.protocol.parseServerMessage
import com.smartcampus.door.core.storage.FileStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private object CtosNoAssets : AssetSource {
    override suspend fun fetch(assetId: String, sha256: String, size: Long): File = error("no download expected")
}

private object CtosSilent : AudioPlayer {
    override suspend fun play(file: File, volumePercent: Int) = Unit
}

private class CtosSink : MessageSink {
    val sent = mutableListOf<Triple<String, JsonElement, String>>()
    override suspend fun send(type: String, payload: JsonElement, id: String) {
        sent += Triple(type, payload, id)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CtosHelpTest {
    private val now = java.time.LocalDate.of(2027, 1, 15).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val help = CtosHelp(listOf(CtosKinds.DIRECTIONS, CtosKinds.ASK, CtosKinds.HELP), listOf(CtosPlace("r1", "B12 · Turing")))

    private fun controller(scope: TestScope) =
        DoorController(FileStorage(Files.createTempDirectory("ctos").toFile()), CtosNoAssets, CtosSilent, scope, zone = ZoneOffset.UTC) { now }

    private suspend fun DoorController.connect() = CtosSink().also { onEvent(LinkEvent.Connected(it)) }
    private suspend fun DoorController.receive(message: ServerMessage) = onEvent(LinkEvent.Message(message))

    @Test
    fun `nothing can be asked while ctOS is not offered`() = runTest {
        val c = controller(this)
        c.connect()
        c.beginCtos(CtosKinds.DIRECTIONS)
        assertNull(c.ctos.value)
    }

    @Test
    fun `the offer comes and goes with the server's word`() = runTest {
        val c = controller(this)
        c.connect()
        c.receive(ServerMessage.CtosHelpSet("H1", help))
        assertEquals(3, c.door.value.ctosHelp?.kinds?.size)
        c.receive(ServerMessage.CtosHelpSet("H2", null))
        assertNull(c.door.value.ctosHelp)
    }

    @Test
    fun `directions need no card, wait for ctOS after being sent, and end with its answer`() = runTest {
        val c = controller(this)
        val sink = c.connect()
        c.receive(ServerMessage.CtosHelpSet("H1", help))
        c.beginCtos(CtosKinds.DIRECTIONS)
        assertEquals(CtosStep.PICK_PLACE, c.ctos.value?.step)

        c.sendCtos(destination = "r1")
        val (type, payload, id) = sink.sent.last()
        assertEquals("ctos.request", type)
        assertEquals("directions", payload.jsonObject["kind"]?.jsonPrimitive?.content)
        assertEquals("r1", payload.jsonObject["destination"]?.jsonPrimitive?.content)

        c.receive(ServerMessage.CtosRequestResult("A1", id, "sent", null))
        assertEquals(CtosStep.SENDING, c.ctos.value?.step)
        c.receive(ServerMessage.CtosRequestResult("A2", "OTHER", "answered", "wrong request"))
        assertEquals(CtosStep.SENDING, c.ctos.value?.step)
        c.receive(ServerMessage.CtosRequestResult("A3", id, "answered", "Second floor"))
        assertEquals(CtosStep.DONE, c.ctos.value?.step)
        assertEquals("Second floor", c.ctos.value?.message)
    }

    @Test
    fun `the AI needs a card that the server says may use it, and the card does not open the staff menu`() = runTest {
        val c = controller(this)
        val sink = c.connect()
        c.receive(ServerMessage.CtosHelpSet("H1", help))
        c.beginCtos(CtosKinds.ASK)
        assertEquals(CtosStep.AWAIT_CARD, c.ctos.value?.step)

        c.onCardRead("04A22B1C")
        val ref = sink.sent.last { it.first == "event.badge" }.third
        c.receive(ServerMessage.CardResult("C1".padEnd(26, '0'), ref, "maintenance", true, "Olga", CardMenu(canAskCtos = false)))
        assertEquals(CtosStep.AWAIT_CARD, c.ctos.value?.step)
        assertNotNull(c.ctos.value?.message)
        assertNull(c.maintenance.value)

        c.onCardRead("04B33C2D")
        val ref2 = sink.sent.last { it.first == "event.badge" }.third
        c.receive(ServerMessage.CardResult("C2".padEnd(26, '0'), ref2, "maintenance", true, "Olga", CardMenu(canAskCtos = true)))
        assertEquals(CtosStep.TYPE, c.ctos.value?.step)
        assertEquals("Olga", c.ctos.value?.by)
        assertNull(c.maintenance.value)

        c.sendCtos(text = "Where is the printer?")
        assertEquals("ask", sink.sent.last().second.jsonObject["kind"]?.jsonPrimitive?.content)
    }

    @Test
    fun `a refusal puts the visitor back where they can try again`() = runTest {
        val c = controller(this)
        val sink = c.connect()
        c.receive(ServerMessage.CtosHelpSet("H1", help))
        c.beginCtos(CtosKinds.DIRECTIONS)
        c.sendCtos(destination = "r1")
        c.receive(ServerMessage.CtosRequestResult("A1", sink.sent.last().third, "refused", "Too many requests, wait a moment"))
        assertEquals(CtosStep.PICK_PLACE, c.ctos.value?.step)
        assertEquals("Too many requests, wait a moment", c.ctos.value?.message)
    }

    @Test
    fun `the messages of the server are understood`() {
        val help = parseServerMessage("""{"v":1,"id":"01H","type":"ctos.help.set","ts":1,"seq":1,"payload":{"help":{"kinds":["directions"],"places":[{"id":"a","label":"A"}]}}}""".toByteArray()).first
        assertEquals(CtosKinds.DIRECTIONS, (help as ServerMessage.CtosHelpSet).help?.kinds?.single())
        val off = parseServerMessage("""{"v":1,"id":"01H","type":"ctos.help.set","ts":1,"seq":1,"payload":{"help":null}}""".toByteArray()).first
        assertNull((off as ServerMessage.CtosHelpSet).help)
    }
}
