package com.smartcampus.door.core.access

import com.smartcampus.door.core.protocol.protocolJson
import com.smartcampus.door.core.util.B64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.security.PublicKey
import java.security.Signature
import java.time.Instant
import java.time.ZoneId

/** Mirror of `packages/protocol/src/access.ts` of the server, which wins on any disagreement. */
object AccessReasons {
    const val GRANTED = "granted"
    const val UNKNOWN_CARD = "unknown_card"
    const val DISABLED = "disabled"
    const val NO_RULE = "no_rule"
    const val RATE_LIMITED = "rate_limited"
    const val NO_CACHE = "no_cache"
    const val CACHE_EXPIRED = "cache_expired"
    const val CLOCK_INVALID = "clock_invalid"
}

/** A unit whose clock is further than this behind the date of its own rules does not trust that clock. */
const val ACCESS_CLOCK_SKEW_MS = 5 * 60_000L

private const val MAX_DOCUMENT_CHARS = 44_000
private const val MAX_RULES = 100
private const val MAX_CARDS = 1_000
private val CARD_UID = Regex("^([0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{20})$")
// Hours and minutes of a day, "00:00" to "23:59".
private val TIME_OF_DAY = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
private const val MINUTES_PER_HOUR = 60

/** When a rule opens: days of the week (0 is Sunday) and minutes since midnight. Equal bounds mean the whole day. */
data class AccessWindow(val days: Set<Int>, val fromMinute: Int, val toMinute: Int, val validFrom: Long? = null, val validUntil: Long? = null)

/** The rules of one door, as signed by the server. [cards] maps a serial number to indexes into [rules]. */
data class AccessDocument(
    val deviceId: String,
    val zone: ZoneId,
    val issuedAt: Long,
    val expiresAt: Long,
    val unlockSeconds: Int,
    val rules: List<AccessWindow>,
    val cards: Map<String, List<Int>>,
)

data class AccessVerdict(val granted: Boolean, val reason: String)

fun AccessWindow.isOpen(at: Long, zone: ZoneId): Boolean {
    if (validFrom != null && at < validFrom) return false
    if (validUntil != null && at >= validUntil) return false
    val local = Instant.ofEpochMilli(at).atZone(zone)
    val day = local.dayOfWeek.value % 7 // java.time counts Monday as 1 and Sunday as 7
    val minute = local.hour * MINUTES_PER_HOUR + local.minute
    if (fromMinute == toMinute) return day in days
    if (fromMinute < toMinute) return day in days && minute >= fromMinute && minute < toMinute
    // Crosses midnight: the day listed is the one the window starts on.
    val previousDay = (day + 6) % 7
    return (day in days && minute >= fromMinute) || (previousDay in days && minute < toMinute)
}

/** Whether [cardUid] opens the door at [at] according to this copy of the rules. */
fun evaluateAccess(document: AccessDocument, cardUid: String, at: Long): AccessVerdict {
    fun refuse(reason: String) = AccessVerdict(false, reason)
    // A clock set back would keep an expired copy alive for ever.
    if (at < document.issuedAt - ACCESS_CLOCK_SKEW_MS) return refuse(AccessReasons.CLOCK_INVALID)
    if (at >= document.expiresAt) return refuse(AccessReasons.CACHE_EXPIRED)
    val indexes = document.cards[cardUid] ?: return refuse(AccessReasons.UNKNOWN_CARD)
    val isOpen = indexes.any { document.rules.getOrNull(it)?.isOpen(at, document.zone) == true }
    return if (isOpen) AccessVerdict(true, AccessReasons.GRANTED) else refuse(AccessReasons.NO_RULE)
}

private const val DOCUMENT_CONTEXT = "smartcampus/v1/document\u0000"
private const val ACCESS_RULES_PURPOSE = "access-rules"

/** True when [signature] (base64, DER) is the server's over exactly these characters, for this use. */
fun isSignedByServer(document: String, signature: String, serverKey: PublicKey): Boolean = runCatching {
    Signature.getInstance("SHA256withECDSA").run {
        initVerify(serverKey)
        update("$DOCUMENT_CONTEXT$ACCESS_RULES_PURPOSE\u0000$document".toByteArray(Charsets.UTF_8))
        verify(B64.decode(signature))
    }
}.getOrDefault(false)

/** Reads a copy of the rules. Null for anything that does not follow the server's schema: such a copy opens nothing. */
fun parseAccessDocument(text: String): AccessDocument? {
    if (text.length > MAX_DOCUMENT_CHARS) return null
    return runCatching { read(protocolJson.parseToJsonElement(text).jsonObject) }.getOrNull()
}

private fun read(root: JsonObject): AccessDocument {
    require(root.number("v") == 1L)
    val rules = root.getValue("rules").jsonArray.map { readWindow(it.jsonObject) }
    val cards = root.getValue("cards").jsonArray
    require(rules.size <= MAX_RULES && cards.size <= MAX_CARDS)
    val unlockSeconds = root.number("unlockSeconds").toInt()
    require(unlockSeconds in 1..60)
    return AccessDocument(
        deviceId = root.text("deviceId"),
        zone = ZoneId.of(root.text("timeZone")),
        issuedAt = root.number("issuedAt"),
        expiresAt = root.number("expiresAt"),
        unlockSeconds = unlockSeconds,
        rules = rules,
        cards = cards.associate(::readCard),
    )
}

private fun readCard(element: JsonElement): Pair<String, List<Int>> {
    val (uid, indexes) = element.jsonArray.also { require(it.size == 2) }
    val serial = uid.jsonPrimitive.content
    require(CARD_UID.matches(serial))
    return serial to indexes.jsonArray.map { it.jsonPrimitive.int }
}

private fun readWindow(rule: JsonObject): AccessWindow {
    val days = (rule.getValue("days") as JsonArray).map { it.jsonPrimitive.int }.toSet()
    require(days.isNotEmpty() && days.all { it in 0..6 })
    return AccessWindow(days, rule.minute("from"), rule.minute("to"), rule.optionalNumber("validFrom"), rule.optionalNumber("validUntil"))
}

private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

private fun JsonObject.number(key: String): Long = getValue(key).jsonPrimitive.long

private fun JsonObject.optionalNumber(key: String): Long? = get(key)?.jsonPrimitive?.long

private fun JsonObject.minute(key: String): Int {
    val time = text(key)
    require(TIME_OF_DAY.matches(time))
    val (hours, minutes) = time.split(":").map(String::toInt)
    return hours * MINUTES_PER_HOUR + minutes
}
