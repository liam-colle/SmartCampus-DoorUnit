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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.smartcampus.door.R
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.smartcampus.door.core.access.AccessDocument
import com.smartcampus.door.core.state.DoorState
import com.smartcampus.door.core.theme.ResolvedTheme
import com.smartcampus.door.core.theme.resolve
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val expiryFormat = DateTimeFormatter.ofPattern("EEEE HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault())

/** What an outage means for the person at the door, in words. */
private fun offlineNotice(rules: AccessDocument?, serverNow: Long): String =
    if (rules != null && serverNow < rules.expiresAt) "Offline: registered cards still work until ${expiryFormat.format(Instant.ofEpochMilli(rules.expiresAt))}"
    else "Offline: no valid access rules, every card is refused"

private data class AccessLook(val palette: Palette, val accent: Color, val theme: ResolvedTheme, val isThemed: Boolean)

/** The theme's colours when the unit has one; otherwise the app's own dark look, whatever the display configuration says. */
@Composable
private fun accessLook(door: DoorState): AccessLook {
    val theme = remember(door.theme) { door.theme.resolve() }
    if (door.theme == null) {
        val colors = MaterialTheme.colorScheme
        return AccessLook(Palette(colors.background, colors.surface, colors.onBackground, colors.onSurfaceVariant), Brand, theme, isThemed = false)
    }
    return AccessLook(paletteFor(door.config, theme), theme.primary?.let(::Color) ?: Brand, theme, isThemed = true)
}

/**
 * The unit as a card reader of its room: which door this is and where to hold the card. It shows no announcements and
 * never sleeps, so that someone arriving at night sees that it will answer.
 */
@Composable
internal fun AccessScreen(door: DoorState, online: Boolean, now: Long, rules: AccessDocument?, fonts: ThemeFonts) {
    val look = accessLook(door)
    val palette = look.palette
    val textStyle = LocalTextStyle.current.copy(fontFamily = fonts.body ?: fontFamilyFor(look.theme.fontFamily))
    ProvideTextStyle(textStyle) {
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.background)) {
        val s = Scale(minOf(maxWidth, maxHeight), LocalDensity.current, look.theme.textScale, look.theme.radiusUnits)
        val header = Modifier.fillMaxWidth().let { if (look.isThemed) it.themedCard(look.theme, palette, look.accent, s) else it }
        Column(
            Modifier.fillMaxSize().padding(s.dp(6f)),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(header, horizontalAlignment = Alignment.CenterHorizontally) {
                val room = door.room
                FitText(room?.name?.ifBlank { room.code } ?: stringResource(R.string.no_room), palette.text, s.sp(11f), FontWeight.SemiBold, Modifier.fillMaxWidth(), maxLines = 2, fontFamily = fonts.heading)
                if (room != null && room.name.isNotBlank()) Text(room.code, color = palette.muted, fontSize = s.sp(5.2f), lineHeight = s.sp(6.5f), fontFamily = fonts.mono)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(s.dp(4f))) {
                Icon(Icons.Filled.Nfc, contentDescription = null, tint = look.accent, modifier = Modifier.size(s.dp(28f)))
                FitText(stringResource(R.string.present_card), palette.text, s.sp(8f), FontWeight.Medium, Modifier.fillMaxWidth(), maxLines = 2, fontFamily = fonts.heading)
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (!online) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(s.dp(1.5f))) {
                        Icon(Icons.Filled.WifiOff, contentDescription = null, tint = palette.muted, modifier = Modifier.size(s.dp(6f)))
                        Text(offlineNotice(rules, now + door.clockOffsetMs), color = palette.muted, fontSize = s.sp(4.2f), lineHeight = s.sp(5.4f), textAlign = TextAlign.Center)
                    }
                } else {
                    Text(stringResource(R.string.access_control), color = palette.muted, fontSize = s.sp(4.2f), lineHeight = s.sp(5.4f))
                }
            }
        }
    }
    }
}
