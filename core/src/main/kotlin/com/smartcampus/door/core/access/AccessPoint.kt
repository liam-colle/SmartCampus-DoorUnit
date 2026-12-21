package com.smartcampus.door.core.access

import com.smartcampus.door.core.newUlid
import com.smartcampus.door.core.protocol.protocolJson
import com.smartcampus.door.core.storage.FileStorage
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.security.PublicKey

/** A passage this unit decided on its own, kept until the server confirms it has stored it. */
@Serializable
data class Passage(val id: String, val badgeUid: String, val at: Long, val granted: Boolean, val reason: String)

@Serializable
private data class SignedRules(val document: String, val signature: String)

/** [offsetMs] is server time minus device time; [latestMs] the latest server-corrected time this unit has seen. */
@Serializable
private data class TrustedClock(val offsetMs: Long = 0, val latestMs: Long = 0)

/** Passages one `access.events` message may carry. */
private const val PASSAGES_PER_MESSAGE = 50

/** Bounds the file during a very long outage. Beyond it the oldest passages are lost. */
const val MAX_KEPT_PASSAGES = 5_000

/** The latest time is written at most this often, to spare the flash memory of the terminal. */
private const val SAVE_CLOCK_EVERY_MS = 60_000L

const val ACCESS_RULES_FILE = "access-rules.json"
const val ACCESS_CLOCK_FILE = "access-clock.json"
const val PASSAGES_FILE = "passages.json"

/**
 * What a unit in access control mode keeps for the times the server cannot be asked: the signed copy of its rules, the
 * time it trusts, the passages it decided alone and the cards still waiting for an answer.
 *
 * The copy is stored exactly as signed and verified again at each start, so editing the file only loses it. Every member
 * is synchronised: a card, the server's answer and the time-out arrive on different threads.
 */
class AccessPoint(
    private val storage: FileStorage,
    private val serverKey: PublicKey,
    private val deviceId: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var trusted: TrustedClock = load(ACCESS_CLOCK_FILE, TrustedClock.serializer()) ?: TrustedClock()
    private var savedLatestMs = trusted.latestMs
    private val passages: MutableList<Passage> = load(PASSAGES_FILE, ListSerializer(Passage.serializer())).orEmpty().toMutableList()
    private val waiting = LinkedHashMap<String, String>()

    @get:Synchronized
    var rules: AccessDocument? = load(ACCESS_RULES_FILE, SignedRules.serializer())?.let(::verified)
        private set

    @get:Synchronized
    val pendingPassages: Int get() = passages.size

    /** Keeps a copy sent by the server. Returns why it was refused, or null. An older copy than the one held changes nothing. */
    @Synchronized
    fun accept(document: String, signature: String): String? {
        val signed = SignedRules(document, signature)
        val received = verified(signed) ?: return "the access rules are not signed by this server"
        if (received.deviceId != deviceId) return "these access rules are for another device"
        val held = rules
        if (held != null && received.issuedAt < held.issuedAt) return null
        storage.write(ACCESS_RULES_FILE, protocolJson.encodeToString(SignedRules.serializer(), signed))
        rules = received
        return null
    }

    /** Forgets the rules, when the unit goes back to showing its room. Passages still to hand over are kept. */
    @Synchronized
    fun clearRules() {
        storage.delete(ACCESS_RULES_FILE)
        rules = null
        waiting.clear()
    }

    /** The server's time, as given when a connection opens. The server is the authority, so it resets the latest time seen. */
    @Synchronized
    fun syncClock(serverTimeMs: Long) {
        trusted = TrustedClock(serverTimeMs - clock(), serverTimeMs)
        saveClock()
    }

    @Synchronized
    fun now(): Long = clock() + trusted.offsetMs

    /** Called regularly, so that the latest time seen follows real time even when nobody presents a card. */
    @Synchronized
    fun rememberTime() {
        val now = now()
        if (now <= trusted.latestMs) return
        trusted = trusted.copy(latestMs = now)
        if (now - savedLatestMs >= SAVE_CLOCK_EVERY_MS) saveClock()
    }

    @Synchronized
    fun hold(ref: String, cardUid: String) {
        waiting[ref] = cardUid
    }

    /** The card waiting under [ref], which stops waiting. Null when it was already answered or decided. */
    @Synchronized
    fun take(ref: String): String? = waiting.remove(ref)

    @Synchronized
    fun waitingRefs(): List<String> = waiting.keys.toList()

    /** The offline decision, recorded for the server. */
    @Synchronized
    fun decideAlone(cardUid: String): AccessVerdict {
        val verdict = verdictFor(cardUid)
        passages += Passage(newUlid(clock()), cardUid, now(), verdict.granted, verdict.reason)
        while (passages.size > MAX_KEPT_PASSAGES) passages.removeAt(0)
        savePassages()
        return verdict
    }

    /** The oldest passages that fit in one message. */
    @Synchronized
    fun nextPassages(): List<Passage> = passages.take(PASSAGES_PER_MESSAGE)

    @Synchronized
    fun forget(ids: Collection<String>) {
        val stored = ids.toSet()
        if (passages.removeAll { it.id in stored }) savePassages()
    }

    private fun verdictFor(cardUid: String): AccessVerdict {
        val held = rules ?: return AccessVerdict(false, AccessReasons.NO_CACHE)
        // A terminal that lost power can come back in the past, which would revive an old copy.
        if (now() < trusted.latestMs - ACCESS_CLOCK_SKEW_MS) return AccessVerdict(false, AccessReasons.CLOCK_INVALID)
        val verdict = evaluateAccess(held, cardUid, now())
        rememberTime()
        return verdict
    }

    private fun verified(signed: SignedRules): AccessDocument? =
        if (isSignedByServer(signed.document, signed.signature, serverKey)) parseAccessDocument(signed.document) else null

    private fun saveClock() {
        savedLatestMs = trusted.latestMs
        storage.write(ACCESS_CLOCK_FILE, protocolJson.encodeToString(TrustedClock.serializer(), trusted))
    }

    private fun savePassages() = storage.write(PASSAGES_FILE, protocolJson.encodeToString(ListSerializer(Passage.serializer()), passages))

    private fun <T> load(file: String, serializer: KSerializer<T>): T? =
        storage.read(file)?.let { runCatching { protocolJson.decodeFromString(serializer, it) }.getOrNull() }
}
