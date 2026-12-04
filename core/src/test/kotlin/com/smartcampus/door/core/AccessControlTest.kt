package com.smartcampus.door.core

import com.smartcampus.door.core.access.ACCESS_CLOCK_SKEW_MS
import com.smartcampus.door.core.access.AccessPoint
import com.smartcampus.door.core.access.AccessReasons
import com.smartcampus.door.core.access.AccessWindow
import com.smartcampus.door.core.access.isOpen
import com.smartcampus.door.core.access.evaluateAccess
import com.smartcampus.door.core.access.isSignedByServer
import com.smartcampus.door.core.access.parseAccessDocument
import com.smartcampus.door.core.audio.AssetSource
import com.smartcampus.door.core.audio.AudioPlayer
import com.smartcampus.door.core.crypto.parseServerKey
import com.smartcampus.door.core.net.LinkEvent
import com.smartcampus.door.core.net.MessageSink
import com.smartcampus.door.core.protocol.DoorModes
import com.smartcampus.door.core.protocol.ServerMessage
import com.smartcampus.door.core.protocol.parseServerMessage
import com.smartcampus.door.core.storage.FileStorage
import com.smartcampus.door.core.util.B64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Signed by `signDocument` of the server's handshake package with a throwaway key: both sides must agree on the bytes. */
private const val SERVER_VECTOR_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEOQjYa/4fl/01QuDVrzxLjqDLyYmToPJ7+lb0MlC9XZtqWAia9x9Wmjh+0SK+/b0qYP/VObGap5+V/pIZj8ViDw=="
private const val SERVER_VECTOR_DOCUMENT =
    """{"v":1,"deviceId":"door-1","timeZone":"Europe/Paris","issuedAt":1796630400000,"expiresAt":1796716800000,"unlockSeconds":5,"rules":[{"days":[1],"from":"08:00","to":"18:00"}],"cards":[["04A22B1C",[0]]]}"""
private const val SERVER_VECTOR_SIGNATURE = "MEQCIG5CcFXH66ZOWpKgmNAkSZTxBIre1qHCgp6RqaIY/1gHAiB1Y1o3p6h6A04yBV+5ztKiX8L78DfqKtKr6w36giqOwQ=="

private const val CARD = "04A22B1C"
private const val HOUR = 3_600_000L
private val PARIS: ZoneId = ZoneId.of("Europe/Paris")

/** Monday 7 December 2026, 10:00 in Paris. */
private val MONDAY_10H = ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, PARIS).toInstant().toEpochMilli()

private val serverKeys = KeyPairGenerator.getInstance("EC").run {
    initialize(ECGenParameterSpec("secp256r1"))
    generateKeyPair()
}

private fun document(deviceId: String = "door-1", issuedAt: Long = MONDAY_10H - HOUR, expiresAt: Long = MONDAY_10H + 23 * HOUR) =
    """{"v":1,"deviceId":"$deviceId","timeZone":"Europe/Paris","issuedAt":$issuedAt,"expiresAt":$expiresAt,"unlockSeconds":5,"rules":[{"days":[1],"from":"08:00","to":"18:00"}],"cards":[["$CARD",[0]]]}"""

private fun sign(document: String): String = B64.encode(
    Signature.getInstance("SHA256withECDSA").run {
        initSign(serverKeys.private)
        update("smartcampus/v1/document\u0000access-rules\u0000$document".toByteArray())
        sign()
    },
)

private object AccessNoDownloads : AssetSource {
    override suspend fun fetch(assetId: String, sha256: String, size: Long): File = error("no download expected")
}

private object AccessNoSound : AudioPlayer {
    override suspend fun play(file: File, volumePercent: Int) = Unit
}

private class AccessSink : MessageSink {
    val sent = mutableListOf<Triple<String, JsonElement, String>>()
    override suspend fun send(type: String, payload: JsonElement, id: String) {
        sent += Triple(type, payload, id)
    }

    fun ofType(type: String) = sent.filter { it.first == type }
}

private fun JsonElement.text(key: String) = (this as JsonObject).getValue(key).jsonPrimitive.content

@OptIn(ExperimentalCoroutinesApi::class)
class AccessControlTest {
    private var now = MONDAY_10H
    private val dir = Files.createTempDirectory("access-test").toFile()

    private fun point() = AccessPoint(FileStorage(dir), serverKeys.public, "door-1") { now }

    private fun controller(scope: TestScope) =
        DoorController(FileStorage(dir), AccessNoDownloads, AccessNoSound, scope.backgroundScope, zone = PARIS, clock = { now }, access = point())

    private suspend fun DoorController.receive(message: ServerMessage) = onEvent(LinkEvent.Message(message))

    private suspend fun accessDoor(scope: TestScope): Pair<DoorController, AccessSink> {
        val controller = controller(scope)
        val sink = AccessSink()
        controller.onEvent(LinkEvent.Connected(sink))
        controller.receive(ServerMessage.SessionReady("S1", buildJsonObject { put("mode", DoorModes.ACCESS) }, now, 0))
        return controller to sink
    }

    private suspend fun DoorController.receiveRules(id: String = "C1", text: String = document()) = receive(ServerMessage.AccessAclSync(id, text, sign(text)))

    @Test
    fun `accepts what the server signs and nothing altered`() {
        val key = parseServerKey(B64.decode(SERVER_VECTOR_KEY))
        assertTrue(isSignedByServer(SERVER_VECTOR_DOCUMENT, SERVER_VECTOR_SIGNATURE, key))
        assertFalse(isSignedByServer(SERVER_VECTOR_DOCUMENT.replace(CARD, "FFFFFFFF"), SERVER_VECTOR_SIGNATURE, key))
        val rules = assertNotNull(parseAccessDocument(SERVER_VECTOR_DOCUMENT))
        assertTrue(evaluateAccess(rules, CARD, MONDAY_10H).granted)
    }

    @Test
    fun `decides like the server`() {
        val rules = assertNotNull(parseAccessDocument(document()))
        assertEquals(AccessReasons.UNKNOWN_CARD, evaluateAccess(rules, "FFFFFFFF", MONDAY_10H).reason)
        assertEquals(AccessReasons.NO_RULE, evaluateAccess(rules, CARD, MONDAY_10H + 12 * HOUR).reason)
        assertEquals(AccessReasons.CACHE_EXPIRED, evaluateAccess(rules, CARD, rules.expiresAt).reason)
        assertEquals(AccessReasons.CLOCK_INVALID, evaluateAccess(rules, CARD, rules.issuedAt - ACCESS_CLOCK_SKEW_MS - 1).reason)
    }

    @Test
    fun `reads a window that crosses midnight from the day it starts`() {
        val night = AccessWindow(setOf(1), 22 * 60, 6 * 60)
        assertTrue(night.isOpen(MONDAY_10H + 13 * HOUR, PARIS)) // Monday 23:00
        assertTrue(night.isOpen(MONDAY_10H + 18 * HOUR, PARIS)) // Tuesday 04:00
        assertFalse(night.isOpen(MONDAY_10H - 6 * HOUR, PARIS)) // Monday 04:00 belongs to Sunday
    }

    @Test
    fun `refuses a malformed copy`() {
        assertNull(parseAccessDocument(document().replace(CARD, "nope")))
        assertNull(parseAccessDocument(document().replace("08:00", "8h")))
        assertNull(parseAccessDocument("{}"))
    }

    @Test
    fun `passes on the server's word while it answers`() = runTest {
        val (controller, sink) = accessDoor(this)
        controller.onCardRead(CARD)
        val tap = sink.ofType("event.badge").single()
        assertNull((tap.second as JsonObject)["intent"])
        controller.receive(ServerMessage.AccessResult("R1", tap.third, true, AccessReasons.GRANTED, "Ada"))
        assertEquals(OUTCOME_PASS_GRANTED, controller.lastCard.value?.outcome)
        advanceTimeBy(ACCESS_DECISION_TIMEOUT_MS + 1)
        runCurrent()
        assertTrue(sink.ofType("access.events").isEmpty())
    }

    @Test
    fun `decides alone when the server is silent and ignores its late answer`() = runTest {
        val (controller, sink) = accessDoor(this)
        controller.receiveRules()
        controller.onCardRead(CARD)
        advanceTimeBy(ACCESS_DECISION_TIMEOUT_MS + 1)
        runCurrent()
        assertEquals(OUTCOME_PASS_GRANTED, controller.lastCard.value?.outcome)
        assertEquals(true, controller.lastCard.value?.offline)
        controller.receive(ServerMessage.AccessResult("R1", sink.ofType("event.badge").single().third, false, AccessReasons.DISABLED, null))
        assertEquals(OUTCOME_PASS_GRANTED, controller.lastCard.value?.outcome)
    }

    @Test
    fun `keeps offline passages until the server confirms them`() = runTest {
        val (controller, _) = accessDoor(this)
        controller.receiveRules()
        controller.onEvent(LinkEvent.Disconnected(-1, "network down", revoked = false))
        controller.onCardRead(CARD)
        assertEquals(OUTCOME_PASS_GRANTED, controller.lastCard.value?.outcome)

        val restarted = controller(this)
        val sink = AccessSink()
        restarted.onEvent(LinkEvent.Connected(sink))
        restarted.receive(ServerMessage.SessionReady("S2", buildJsonObject { put("mode", DoorModes.ACCESS) }, now, 0))
        val events = (sink.ofType("access.events").single().second as JsonObject).getValue("events").jsonArray
        val passage = events.single().jsonObject
        assertEquals(CARD, passage.text("badgeUid"))
        restarted.receive(ServerMessage.AccessEventsAck("A1", listOf(passage.text("id"))))
        assertEquals(0, point().pendingPassages)
    }

    @Test
    fun `refuses everyone without a copy, after it expired, or with a clock set back`() = runTest {
        val (controller, _) = accessDoor(this)
        controller.onEvent(LinkEvent.Disconnected(-1, "network down", revoked = false))
        controller.onCardRead(CARD)
        assertEquals(AccessReasons.NO_CACHE, controller.lastCard.value?.reason)

        val unit = point()
        val text = document(issuedAt = MONDAY_10H - 10 * HOUR)
        assertNull(unit.accept(text, sign(text)))
        unit.syncClock(now)
        now -= HOUR
        assertEquals(AccessReasons.CLOCK_INVALID, point().decideAlone(CARD).reason)
        now = MONDAY_10H + 48 * HOUR
        assertEquals(AccessReasons.CACHE_EXPIRED, point().decideAlone(CARD).reason)
    }

    @Test
    fun `refuses rules for another door or signed by someone else`() = runTest {
        val (controller, sink) = accessDoor(this)
        controller.receiveRules("C1", document(deviceId = "door-2"))
        controller.receive(ServerMessage.AccessAclSync("C2", document(), SERVER_VECTOR_SIGNATURE))
        assertEquals(2, sink.ofType("nack").size)
        assertNull(controller.accessRules)
    }

    @Test
    fun `asks for the menu instead of passage when the person chose it`() = runTest {
        val (controller, sink) = accessDoor(this)
        controller.requestMenu()
        controller.onCardRead(CARD)
        assertEquals("menu", sink.ofType("event.badge").single().second.text("intent"))
        assertFalse(controller.menuRequested.value)
    }

    @Test
    fun `forgets the rules when it goes back to showing its room`() = runTest {
        val (controller, _) = accessDoor(this)
        controller.receiveRules()
        controller.receive(ServerMessage.DoorModeSet("M1", DoorModes.DISPLAY))
        assertNull(controller.accessRules)
        assertNull(point().rules)
    }

    @Test
    fun `reads the access messages of the server`() {
        fun parse(type: String, payload: String) = parseServerMessage("""{"v":1,"id":"X","type":"$type","ts":0,"seq":1,"payload":$payload}""".toByteArray()).first
        assertEquals(DoorModes.ACCESS, (parse("door.mode.set", """{"mode":"access"}""") as ServerMessage.DoorModeSet).mode)
        assertEquals(listOf("a"), (parse("access.events.ack", """{"ids":["a"]}""") as ServerMessage.AccessEventsAck).ids)
        assertFalse((parse("access.result", """{"ref":"r","granted":false,"reason":"no_rule","unlockSeconds":5}""") as ServerMessage.AccessResult).granted)
    }
}
