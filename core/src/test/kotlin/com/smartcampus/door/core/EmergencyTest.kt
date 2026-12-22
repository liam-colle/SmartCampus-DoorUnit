package com.smartcampus.door.core

import com.smartcampus.door.core.audio.AlarmPlayer
import com.smartcampus.door.core.audio.AlarmSynth
import com.smartcampus.door.core.audio.AssetSource
import com.smartcampus.door.core.audio.AudioPlayer
import com.smartcampus.door.core.net.LinkEvent
import com.smartcampus.door.core.net.MessageSink
import com.smartcampus.door.core.protocol.AudioPlay
import com.smartcampus.door.core.protocol.AudioSettings
import com.smartcampus.door.core.protocol.Emergency
import com.smartcampus.door.core.protocol.ServerMessage
import com.smartcampus.door.core.protocol.TimeWindow
import com.smartcampus.door.core.protocol.protocolJson
import com.smartcampus.door.core.storage.FileStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RecordingAlarm : AlarmPlayer {
    val events = mutableListOf<String>()
    override fun start(kind: String, level: Float) {
        events += "start $kind ${"%.2f".format(level)}"
    }

    override fun duck(on: Boolean) {
        events += if (on) "duck" else "unduck"
    }

    override fun stop() {
        events += "stop"
    }
}

private object NoAssets : AssetSource {
    override suspend fun fetch(assetId: String, sha256: String, size: Long): File = error("no downloads in this test")
}

private object SilentPlayer : AudioPlayer {
    override suspend fun play(file: File, volumePercent: Int) = Unit
}

private class Sink : MessageSink {
    val sent = mutableListOf<Pair<String, JsonElement>>()
    override suspend fun send(type: String, payload: JsonElement, id: String) {
        sent += type to payload
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class EmergencyTest {
    private val noon = java.time.LocalDate.of(2027, 1, 15).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val night = java.time.LocalDate.of(2027, 1, 15).atTime(23, 30).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun emergency(id: String = "E1", kind: String = "fire", test: Boolean = false, volume: Int = 20) =
        Emergency(id, kind, "Fire alarm", "Leave the building.", testMode = test, testVolume = volume, startedAt = 1)

    private fun controller(scope: TestScope, alarm: AlarmPlayer, now: Long = noon, dir: File = Files.createTempDirectory("emergency-test").toFile()) =
        DoorController(FileStorage(dir), NoAssets, SilentPlayer, scope, alarm, ZoneOffset.UTC) { now }

    private suspend fun DoorController.receive(message: ServerMessage) = onEvent(LinkEvent.Message(message))

    @Test
    fun a_real_emergency_sounds_at_full_level_until_cleared() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ServerMessage.EmergencySet("C1", emergency()))
        assertEquals("E1", controller.door.value.emergency?.emergencyId)
        assertEquals(listOf("start fire 1.00"), alarm.events)

        controller.receive(ServerMessage.EmergencyClear("C2", "E1"))
        assertNull(controller.door.value.emergency)
        assertEquals("stop", alarm.events.last())
    }

    private fun ctos(id: String, alarm: String?, volume: Int? = null) = ServerMessage.CtosScreenSet("K$id$volume", com.smartcampus.door.core.protocol.CtosScreen(screenId = id, tab = "ctOS EMERGENCY", kind = "emergency", alarm = alarm, alarmVolume = volume))

    @Test
    fun the_volume_ctos_sets_replaces_the_default_level_and_changing_it_restarts_the_loop_at_the_new_level() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ctos("S1", "lockdown", 35))
        assertEquals("start ctos-lockdown 0.35", alarm.events.last())
        controller.receive(ctos("S1", "lockdown", 20))
        assertEquals("start ctos-lockdown 0.20", alarm.events.last())
        controller.receive(ctos("S1", "lockdown", 0))
        assertEquals("stop", alarm.events.last())
    }

    @Test
    fun a_live_ctos_screen_keeps_the_latest_picture_of_its_own_screen_and_ignores_the_others() = runTest {
        val controller = controller(this, RecordingAlarm())
        val screen = com.smartcampus.door.core.protocol.CtosScreen(screenId = "L1", tab = "Entrance", kind = "live", header = com.smartcampus.door.core.protocol.CtosHeader("Entrance camera", "RTSP", "Hall"))
        controller.receive(ServerMessage.CtosScreenSet("K1", screen))
        controller.receive(ServerMessage.CtosScreenFrame("F1", "OTHER", byteArrayOf(1)))
        assertEquals(null, controller.ctosFrame.value)
        controller.receive(ServerMessage.CtosScreenFrame("F2", "L1", byteArrayOf(1, 2, 3)))
        assertEquals(3, controller.ctosFrame.value?.jpeg?.size)
        assertEquals("Hall", controller.door.value.ctosScreen?.header?.location)
        // a picture of a screen that is not open is dropped, and a new screen starts without the old picture
        controller.receive(ServerMessage.CtosScreenSet("K2", screen.copy(screenId = "L2")))
        assertEquals(null, controller.ctosFrame.value)
    }

    @Test
    fun a_ctos_screen_sounds_its_campus_loop_while_it_is_open_and_not_again_for_the_same_screen() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ctos("S1", "lockdown"))
        controller.receive(ctos("S1", "lockdown"))
        assertEquals(listOf("start ctos-lockdown 0.64"), alarm.events)
        controller.receive(ServerMessage.CtosScreenClear("K2", "*"))
        assertEquals("stop", alarm.events.last())
    }

    @Test
    fun a_ctos_warning_is_silent_in_quiet_hours_but_a_ctos_emergency_is_not() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm, now = night)
        controller.receive(ServerMessage.AudioSettingsSet("S1", AudioSettings(volume = 0, quietHours = TimeWindow(enabled = true, from = "22:00", to = "06:00"))))
        controller.receive(ctos("S1", "notice"))
        assertTrue(alarm.events.none { it.startsWith("start") })
        controller.receive(ctos("S2", "shutdown"))
        assertEquals("start ctos-shutdown 0.53", alarm.events.last())
    }

    @Test
    fun an_emergency_of_the_campus_has_the_speaker_and_the_ctos_loop_comes_back_after_it() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ctos("S1", "lockdown"))
        controller.receive(ServerMessage.EmergencySet("C1", emergency()))
        assertEquals("start fire 1.00", alarm.events.last())
        controller.receive(ServerMessage.EmergencyClear("C2", "E1"))
        assertEquals("start ctos-lockdown 0.64", alarm.events.last())
    }

    @Test
    fun a_real_emergency_ignores_the_volume_setting_and_quiet_hours() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm, now = night)
        val quiet = AudioSettings(volume = 0, quietHours = TimeWindow(enabled = true, from = "22:00", to = "06:00"))
        controller.receive(ServerMessage.AudioSettingsSet("S1", quiet))
        controller.receive(ServerMessage.EmergencySet("C1", emergency(kind = "bomb")))
        assertEquals(listOf("start bomb 1.00"), alarm.events)
    }

    @Test
    fun a_test_plays_at_its_own_volume_and_stays_silent_in_quiet_hours() = runTest {
        val loud = RecordingAlarm()
        controller(this, loud).receive(ServerMessage.EmergencySet("C1", emergency(test = true, volume = 15)))
        assertEquals(listOf("start fire 0.15"), loud.events)

        val quiet = RecordingAlarm()
        val atNight = controller(this, quiet, now = night)
        atNight.receive(ServerMessage.AudioSettingsSet("S1", AudioSettings(quietHours = TimeWindow(enabled = true, from = "22:00", to = "06:00"))))
        atNight.receive(ServerMessage.EmergencySet("C2", emergency(test = true, volume = 15)))
        assertEquals(listOf("stop"), quiet.events) // the screen still shows the test, the speaker stays off
        assertEquals("E1", atNight.door.value.emergency?.emergencyId)
    }

    @Test
    fun the_alarm_steps_back_while_an_urgent_read_out_plays_and_comes_back_after() = runTest {
        val alarm = RecordingAlarm()
        val assets = object : AssetSource {
            override suspend fun fetch(assetId: String, sha256: String, size: Long): File = File.createTempFile("voice", ".wav")
        }
        val player = object : AudioPlayer {
            override suspend fun play(file: File, volumePercent: Int) {
                alarm.events += "speak $volumePercent"
            }
        }
        val controller = DoorController(FileStorage(Files.createTempDirectory("duck-test").toFile()), assets, player, this, alarm, ZoneOffset.UTC) { noon }
        controller.receive(ServerMessage.EmergencySet("C1", emergency()))
        controller.receive(ServerMessage.AudioPlayRequest("A1", AudioPlay("n1", "Evacuate", "asset1", "0".repeat(64), 10, urgent = true)))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("start fire 1.00", "duck", "speak 100", "unduck"), alarm.events)

        // An ordinary announcement does not touch the alarm.
        controller.receive(ServerMessage.AudioPlayRequest("A2", AudioPlay("n2", "Bell", "asset2", "0".repeat(64), 10)))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("start fire 1.00", "duck", "speak 100", "unduck", "speak 80"), alarm.events)
    }

    @Test
    fun the_alarm_also_steps_back_for_the_read_out_of_a_test_emergency() = runTest {
        val alarm = RecordingAlarm()
        val assets = object : AssetSource {
            override suspend fun fetch(assetId: String, sha256: String, size: Long): File = File.createTempFile("voice", ".wav")
        }
        val player = object : AudioPlayer {
            override suspend fun play(file: File, volumePercent: Int) {
                alarm.events += "speak $volumePercent"
            }
        }
        val controller = DoorController(FileStorage(Files.createTempDirectory("duck-test").toFile()), assets, player, this, alarm, ZoneOffset.UTC) { noon }
        controller.receive(ServerMessage.EmergencySet("C1", emergency(test = true, volume = 40)))
        // A test read-out is not urgent, but it names its emergency.
        controller.receive(ServerMessage.AudioPlayRequest("A1", AudioPlay("n1", "Test", "asset1", "0".repeat(64), 10, emergencyId = "E1")))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("start fire 0.40", "duck", "speak 80", "unduck"), alarm.events)
    }

    @Test
    fun a_power_cut_is_a_soft_alarm() {
        assertEquals(0.35f, alarmLevel(emergency(kind = "power"), inQuietHours = false))
        assertEquals(1f, alarmLevel(emergency(kind = "nuclear"), inQuietHours = false))
    }

    @Test
    fun a_newer_emergency_replaces_the_alarm_and_an_old_clear_does_not_end_it() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ServerMessage.EmergencySet("C1", emergency("E1", "fire")))
        controller.receive(ServerMessage.EmergencySet("C2", emergency("E2", "seismic")))
        controller.receive(ServerMessage.EmergencyClear("C3", "E1"))

        assertEquals("E2", controller.door.value.emergency?.emergencyId)
        assertEquals(listOf("start fire 1.00", "start seismic 1.00"), alarm.events)
    }

    @Test
    fun a_restart_keeps_the_alarm_going_and_a_replayed_start_does_not_restart_it() = runTest {
        val dir = Files.createTempDirectory("emergency-restart").toFile()
        controller(this, RecordingAlarm(), dir = dir).receive(ServerMessage.EmergencySet("C1", emergency()))

        val alarm = RecordingAlarm()
        val restarted = controller(this, alarm, dir = dir)
        assertEquals(listOf("start fire 1.00"), alarm.events)

        val sink = Sink().also { restarted.onEvent(LinkEvent.Connected(it)) }
        val desired = buildJsonObject { put("emergency", protocolJson.encodeToJsonElement(Emergency.serializer(), emergency())) }
        restarted.receive(ServerMessage.SessionReady("R1", desired, noon, 0))
        assertEquals(1, alarm.events.size)
        assertEquals("E1", sink.sent.first { it.first == "state.report" }.second.jsonObject["state"]!!.jsonObject["emergency"]!!.toString().trim('"'))
    }

    @Test
    fun the_desired_state_without_an_emergency_ends_one_we_missed_the_clear_for() = runTest {
        val alarm = RecordingAlarm()
        val controller = controller(this, alarm)
        controller.receive(ServerMessage.EmergencySet("C1", emergency()))
        Sink().also { controller.onEvent(LinkEvent.Connected(it)) }

        controller.receive(ServerMessage.SessionReady("R1", buildJsonObject { put("emergency", JsonNull) }, noon, 0))
        assertNull(controller.door.value.emergency)
        assertEquals("stop", alarm.events.last())
    }

    @Test
    fun every_alarm_renders_a_loud_seamless_distinct_loop() {
        val kinds = listOf("fire", "biohazard", "nuclear", "bomb", "seismic", "power")
        val loops = kinds.associateWith { AlarmSynth.cycle(it) }
        for ((kind, samples) in loops) {
            val peak = samples.maxOf { abs(it.toInt()) }
            assertTrue(peak in 25_000..Short.MAX_VALUE, "$kind peak $peak")
            // The jump from the last sample back to the first is no bigger than the signal's own steepest step (no audible click).
            val steepest = samples.toList().zipWithNext { a, b -> abs(b - a) }.max()
            val wrapJump = abs(samples.first() - samples.last())
            assertTrue(wrapJump <= 2 * steepest, "$kind wrap jump $wrapJump vs steepest step $steepest")
            assertTrue(samples.size >= AlarmSynth.SAMPLE_RATE * 3 / 2, "$kind is at least a second and a half")
        }
        assertEquals(kinds.size, loops.values.map { it.toList().hashCode() }.toSet().size)
        assertNotEquals(AlarmSynth.cycle("fire").toList(), AlarmSynth.cycle("power").toList())
    }

    @Test
    fun the_fire_alarm_is_the_evacuation_rhythm_three_pulses_a_second_apart_then_a_long_rest() {
        val rate = AlarmSynth.SAMPLE_RATE
        val loop = AlarmSynth.cycle("fire")
        assertEquals(rate * 4, loop.size)
        fun peakBetween(from: Double, to: Double) = (from * rate).toInt().until((to * rate).toInt()).maxOf { abs(loop[it].toInt()) }
        // A quiet held tone runs under the whole alarm, so the rests are quieter than the pulses, not silent.
        for (start in 0..2) {
            assertTrue(peakBetween(start + 0.05, start + 0.45) > 2.0 * peakBetween(start + 0.7, start + 0.95), "pulse $start stands out from the gap after it")
        }
        assertTrue(peakBetween(0.05, 0.45) > 2.0 * peakBetween(2.7, 3.95), "then a long rest, quieter than the pulses")
    }

    @Test
    fun a_loop_asked_at_another_rate_keeps_its_length_in_seconds() {
        for (kind in listOf("fire", "seismic", "nuclear")) {
            val seconds = AlarmSynth.cycle(kind).size.toDouble() / AlarmSynth.SAMPLE_RATE
            for (rate in listOf(16_000, 44_100)) {
                assertEquals(seconds, AlarmSynth.cycle(kind, rate).size.toDouble() / rate, 0.01, "$kind at $rate")
            }
        }
    }

    @Test
    fun an_unknown_kind_still_sounds_an_alarm() {
        assertTrue(AlarmSynth.cycle("alien-landing").any { it.toInt() != 0 })
    }

    @Test
    fun the_alert_always_has_five_lines_the_last_two_depend_on_the_kind_and_on_a_test() {
        for (kind in listOf("fire", "biohazard", "nuclear", "bomb", "seismic", "power", "alien-landing")) {
            assertEquals(5, com.smartcampus.door.core.state.emergencySteps(kind, false).size, kind)
        }
        assertEquals("Do not re-enter until staff allow it.", com.smartcampus.door.core.state.emergencySteps("fire", false)[3])
        assertEquals("Wait for staff to give the all clear.", com.smartcampus.door.core.state.emergencySteps("biohazard", false)[3])
        assertEquals("This is a test. No action is needed.", com.smartcampus.door.core.state.emergencySteps("fire", true)[4])
    }
}
