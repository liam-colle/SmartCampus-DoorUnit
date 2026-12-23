package com.smartcampus.door.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.smartcampus.door.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartcampus.door.core.CardEvent
import com.smartcampus.door.core.OUTCOME_CHECKING
import com.smartcampus.door.core.OUTCOME_OFFLINE
import com.smartcampus.door.core.OUTCOME_PASS_GRANTED
import com.smartcampus.door.core.OUTCOME_PASS_REFUSED
import com.smartcampus.door.core.access.AccessReasons
import com.smartcampus.door.core.protocol.CardOutcome

/** How long the confirmation stays before the door, or the maintenance menu, shows again. */
const val CARD_RESULT_SCREEN_MS = 1_500L

private val Granted = Color(0xFF00A86B)
private val Denied = Color(0xFFE5484D)

private class Verdict(val icon: ImageVector, val color: Color, val title: String, val detail: String)

/**
 * The card was read, so say so, and say whether it was accepted. Every outcome has its own wording:
 * a card whose number was read is never reported as "not recognised" (it is simply not registered).
 */
@Composable
private fun verdictFor(card: CardEvent): Verdict {
    val name = card.name?.takeIf { it.isNotBlank() }
    return when (card.outcome) {
        OUTCOME_PASS_GRANTED -> Verdict(Icons.Filled.Check, Granted, stringResource(R.string.access_granted), name?.let { stringResource(R.string.welcome_name, it) } ?: if (card.offline) stringResource(R.string.checked_offline) else stringResource(R.string.come_in))
        OUTCOME_PASS_REFUSED -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.access_refused), refusalDetail(card.reason))
        OUTCOME_CHECKING -> Verdict(Icons.Filled.Nfc, Color(0xFF8A9A92), stringResource(R.string.card_read), stringResource(R.string.checking))
        CardOutcome.MAINTENANCE -> Verdict(Icons.Filled.Check, Granted, stringResource(R.string.access_granted), name?.let { stringResource(R.string.opening_maintenance_name, it) } ?: stringResource(R.string.opening_maintenance))
        CardOutcome.RECOGNISED -> Verdict(Icons.Filled.Check, Granted, stringResource(R.string.access_granted), name?.let { stringResource(R.string.welcome_name, it) } ?: stringResource(R.string.welcome))
        CardOutcome.CAPTURED -> Verdict(Icons.Filled.Check, Granted, stringResource(R.string.card_read), stringResource(R.string.added_registration))
        CardOutcome.DUPLICATE -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.already_read), stringResource(R.string.card_already_added))
        CardOutcome.ALREADY_REGISTERED -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.already_registered), stringResource(R.string.card_belongs))
        CardOutcome.DISABLED -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.access_denied), stringResource(R.string.card_disabled))
        CardOutcome.RATE_LIMITED -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.access_denied), stringResource(R.string.too_many_cards))
        OUTCOME_OFFLINE -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.card_read), stringResource(R.string.offline_card))
        CardOutcome.UNKNOWN -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.access_denied), stringResource(R.string.card_unknown))
        else -> Verdict(Icons.Filled.Close, Denied, stringResource(R.string.card_read), stringResource(R.string.server_no_answer))
    }
}

@Composable
private fun refusalDetail(reason: String?): String = when (reason) {
    AccessReasons.UNKNOWN_CARD -> stringResource(R.string.card_not_for_door)
    AccessReasons.DISABLED -> stringResource(R.string.card_disabled)
    AccessReasons.NO_RULE -> stringResource(R.string.not_allowed_now)
    AccessReasons.RATE_LIMITED -> stringResource(R.string.too_many_cards)
    AccessReasons.NO_CACHE, AccessReasons.CACHE_EXPIRED -> stringResource(R.string.offline_rules_expired)
    AccessReasons.CLOCK_INVALID -> stringResource(R.string.offline_clock)
    else -> stringResource(R.string.not_allowed)
}

/** Full-screen confirmation of a card read. Shown briefly before the maintenance menu opens. */
@Composable
fun CardResultScreen(card: CardEvent) {
    val verdict = verdictFor(card)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.size(120.dp).clip(CircleShape).background(verdict.color), contentAlignment = Alignment.Center) {
                Icon(verdict.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(72.dp))
            }
            Text(verdict.title, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
            Text(verdict.detail, fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
