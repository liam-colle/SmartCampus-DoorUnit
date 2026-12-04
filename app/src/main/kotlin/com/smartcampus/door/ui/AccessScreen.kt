package com.smartcampus.door.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.smartcampus.door.core.access.AccessDocument
import com.smartcampus.door.core.state.DoorState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val expiryFormat = DateTimeFormatter.ofPattern("EEEE HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault())

/** What an outage means for the person at the door, in words. */
private fun offlineNotice(rules: AccessDocument?, serverNow: Long): String =
    if (rules != null && serverNow < rules.expiresAt) "Offline: registered cards still work until ${expiryFormat.format(Instant.ofEpochMilli(rules.expiresAt))}"
    else "Offline: no valid access rules, every card is refused"

/**
 * The unit as a card reader of its room: which door this is and where to hold the card. It shows no announcements and
 * never sleeps, so that someone arriving at night sees that it will answer.
 */
@Composable
fun AccessScreen(door: DoorState, online: Boolean, now: Long, rules: AccessDocument?) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val s = Scale(minOf(maxWidth, maxHeight), LocalDensity.current)
        Column(
            Modifier.fillMaxSize().padding(s.dp(6f)),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val room = door.room
                FitText(room?.name?.ifBlank { room.code } ?: "No room linked", colors.onBackground, s.sp(11f), FontWeight.SemiBold, Modifier.fillMaxWidth(), maxLines = 2)
                if (room != null && room.name.isNotBlank()) Text(room.code, color = colors.onSurfaceVariant, fontSize = s.sp(5.2f), lineHeight = s.sp(6.5f))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(s.dp(4f))) {
                Icon(Icons.Filled.Nfc, contentDescription = null, tint = Brand, modifier = Modifier.size(s.dp(28f)))
                FitText("Present your card", colors.onBackground, s.sp(8f), FontWeight.Medium, Modifier.fillMaxWidth(), maxLines = 2)
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (!online) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(s.dp(1.5f))) {
                        Icon(Icons.Filled.WifiOff, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(s.dp(6f)))
                        Text(offlineNotice(rules, now + door.clockOffsetMs), color = colors.onSurfaceVariant, fontSize = s.sp(4.2f), lineHeight = s.sp(5.4f), textAlign = TextAlign.Center)
                    }
                } else {
                    Text("Access control", color = colors.onSurfaceVariant, fontSize = s.sp(4.2f), lineHeight = s.sp(5.4f))
                }
            }
        }
    }
}
