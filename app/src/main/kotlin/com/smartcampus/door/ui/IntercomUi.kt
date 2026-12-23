package com.smartcampus.door.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.smartcampus.door.R
import com.smartcampus.door.core.CTOS_TEXT_MAX
import com.smartcampus.door.core.CtosRequestState
import com.smartcampus.door.core.CtosStep
import com.smartcampus.door.core.protocol.CtosHelp
import com.smartcampus.door.core.protocol.CtosKinds
import com.smartcampus.door.core.protocol.CtosRequestStates
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartcampus.door.core.CallPhase
import com.smartcampus.door.core.CallSession
import com.smartcampus.door.core.protocol.CallPeer
import com.smartcampus.door.core.IntercomState
import kotlinx.coroutines.delay

/** The extras menu closes by itself, and so does an announcer panel nobody is using, so a terminal is never left to the next person. */
private const val IDLE_CLOSE_MS = 30_000L
private const val ANNOUNCER_IDLE_CLOSE_MS = 60_000L

/** How long the answer of ctOS stays on the screen. */
private const val CTOS_DONE_MS = 20_000L

/** The swipe starts within this distance (dp) of the right edge and goes at least [SWIPE_DP] towards the middle. */
private const val EDGE_DP = 40
private const val SWIPE_DP = 100

/**
 * What the door shows when nothing else is on top of it: nothing but a barely visible tick at the right edge. The extras menu opens
 * by putting a finger on the right edge and sliding it towards the middle, a gesture nobody makes by accident. Transparent
 * otherwise, so the door stays what it is.
 */
@Composable
fun ExtrasEntry(onOpen: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                var fromEdge = false
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        fromEdge = start.x > size.width - EDGE_DP.dp.toPx()
                        dragged = 0f
                    },
                    onDragEnd = { if (fromEdge && dragged < -SWIPE_DP.dp.toPx()) onOpen() },
                    onDragCancel = { fromEdge = false },
                ) { _, amount -> dragged += amount }
            },
    ) {
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(width = 3.dp, height = 36.dp)
                .clip(RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
        )
    }
}

/**
 * The side menu: a grid of tiles, each with an icon and the words for what it does, that reflows by itself for a phone held upright
 * or on its side. It takes its colours, corners and type from the theme the server sent, so it looks like the rest of the door.
 * The ctOS tiles exist only while the server says ctOS is on ([ctosHelp] non-null). The announcement needs a card first, checked
 * by the server (see `DoorController.intercom`): this screen only says "hold your card" while it waits.
 */
@Composable
fun ExtrasMenu(
    intercom: IntercomState,
    onIntercom: () -> Unit,
    onCallPeer: (CallPeer) -> Unit,
    onCloseList: () -> Unit,
    onAnnounce: () -> Unit,
    onCancelAnnounce: () -> Unit,
    onDismissNotice: () -> Unit,
    onClose: () -> Unit,
    /** Only for a unit in access control mode, where a card asks to pass: the menu has to be asked for first. */
    onStaffMenu: (() -> Unit)? = null,
    awaitingMenuCard: Boolean = false,
    ctosHelp: CtosHelp? = null,
    ctos: CtosRequestState? = null,
    onCtosBegin: (String) -> Unit = {},
    onCtosSend: (destination: String?, text: String?) -> Unit = { _, _ -> },
    onCtosClose: () -> Unit = {},
) {
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(touches) {
        delay(IDLE_CLOSE_MS)
        onClose()
    }
    // An answer from ctOS stays long enough to be read, then the screen goes back to the grid.
    LaunchedEffect(ctos?.step, ctos?.message) {
        if (ctos?.step == CtosStep.DONE) {
            delay(CTOS_DONE_MS)
            onCtosClose()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        touches++
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                awaitingMenuCard -> Panel(stringResource(R.string.staff_menu), stringResource(R.string.hold_card_menu), onBack = onClose, backLabel = stringResource(R.string.cancel))
                intercom.awaitingCard -> Panel(stringResource(R.string.announcement), stringResource(R.string.hold_card_announce), error = intercom.error, onBack = onCancelAnnounce, backLabel = stringResource(R.string.cancel))
                intercom.choosingPeer -> PeerList(intercom, onCallPeer, onCloseList)
                ctos != null -> CtosFlow(ctos, ctosHelp, onCtosSend, onCtosClose)
                else -> Grid(intercom, onIntercom, onAnnounce, onStaffMenu, ctosHelp, onCtosBegin, onDismissNotice, onClose)
            }
        }
    }
}

@Composable
private fun Header(title: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** One screen of words with a way back: the waiting-for-a-card states. */
@Composable
private fun Panel(title: String, body: String, error: String? = null, onBack: () -> Unit, backLabel: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        TileCard(Modifier.fillMaxWidth().padding(4.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodyLarge)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text(backLabel) }
            }
        }
    }
}

@Composable
private fun ColumnScope.PeerList(intercom: IntercomState, onCallPeer: (CallPeer) -> Unit, onCloseList: () -> Unit) {
    Header(stringResource(R.string.intercom))
    val peers = intercom.peers
    when {
        peers == null -> Text(stringResource(R.string.looking_for_terminals), color = MaterialTheme.colorScheme.onSurfaceVariant)
        peers.isEmpty() -> Text(stringResource(R.string.no_other_terminal), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(peers) { peer ->
                TileCard(Modifier.fillMaxWidth(), enabled = peer.online, onClick = { onCallPeer(peer) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(if (peer.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
                        Text(if (peer.online) peer.name else stringResource(R.string.peer_offline, peer.name), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    OutlinedButton(onClick = onCloseList, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.back)) }
}

/** The tiles. Adaptive columns: two on an upright phone, more on its side, always at least the width of a finger-sized tile. */
@Composable
private fun ColumnScope.Grid(
    intercom: IntercomState,
    onIntercom: () -> Unit,
    onAnnounce: () -> Unit,
    onStaffMenu: (() -> Unit)?,
    ctosHelp: CtosHelp?,
    onCtosBegin: (String) -> Unit,
    onDismissNotice: () -> Unit,
    onClose: () -> Unit,
) {
    Header(stringResource(R.string.menu_title)) {
        IconButton(onClick = { onDismissNotice(); onClose() }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close)) }
    }
    intercom.callNotice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Tile(stringResource(R.string.intercom), stringResource(R.string.intercom_hint), Icons.Filled.Call) { onDismissNotice(); onIntercom() } }
        item { Tile(stringResource(R.string.announcement), stringResource(R.string.announcement_hint), Icons.Filled.Mic, onClick = onAnnounce) }
        onStaffMenu?.let { open -> item { Tile(stringResource(R.string.staff_menu), stringResource(R.string.staff_menu_hint), Icons.Filled.Build, onClick = open) } }
        if (ctosHelp != null && ctosHelp.kinds.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("ctOS", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            if (CtosKinds.DIRECTIONS in ctosHelp.kinds) item { Tile(stringResource(R.string.directions), stringResource(R.string.directions_hint), Icons.Filled.Place) { onCtosBegin(CtosKinds.DIRECTIONS) } }
            if (CtosKinds.ASK in ctosHelp.kinds) item { Tile(stringResource(R.string.ask_ai), stringResource(R.string.ask_ai_hint), Icons.Filled.AutoAwesome, locked = true) { onCtosBegin(CtosKinds.ASK) } }
            if (CtosKinds.HELP in ctosHelp.kinds) item { Tile(stringResource(R.string.other_help), stringResource(R.string.other_help_hint), Icons.Filled.SupportAgent, locked = true) { onCtosBegin(CtosKinds.HELP) } }
        }
    }
}

/** A bordered, rounded surface in the theme's own colours and corner radius. */
@Composable
private fun TileCard(modifier: Modifier = Modifier, enabled: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = MaterialTheme.shapes.large
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)
    if (onClick == null) Card(modifier, shape = shape, border = border, colors = colors) { content() }
    else Card(onClick = onClick, modifier = modifier, enabled = enabled, shape = shape, border = border, colors = colors) { content() }
}

@Composable
private fun Tile(title: String, hint: String, icon: ImageVector, locked: Boolean = false, onClick: () -> Unit) {
    TileCard(Modifier.fillMaxWidth().heightIn(min = 128.dp), onClick = onClick) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                // The icon sits in a chip tinted with the accent, as everywhere in SmartCampus.
                Box(
                    Modifier.size(44.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                if (locked) Icon(Icons.Filled.Lock, contentDescription = stringResource(R.string.card_needed), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The steps of a request to ctOS, one screen each. */
@Composable
private fun ColumnScope.CtosFlow(ctos: CtosRequestState, help: CtosHelp?, onSend: (String?, String?) -> Unit, onClose: () -> Unit) {
    val title = stringResource(when (ctos.kind) { CtosKinds.DIRECTIONS -> R.string.directions; CtosKinds.ASK -> R.string.ask_ai; else -> R.string.other_help })
    when (ctos.step) {
        CtosStep.AWAIT_CARD -> Panel(title, stringResource(R.string.hold_card_ctos), error = ctos.message, onBack = onClose, backLabel = stringResource(R.string.cancel))
        CtosStep.SENDING -> Panel(title, stringResource(R.string.waiting_ctos), onBack = onClose, backLabel = stringResource(R.string.cancel))
        CtosStep.DONE -> Panel(
            title,
            ctos.message ?: stringResource(if (ctos.result == CtosRequestStates.DECLINED) R.string.ctos_declined else R.string.ctos_answered),
            onBack = onClose,
            backLabel = stringResource(R.string.close),
        )
        CtosStep.PICK_PLACE -> {
            var filter by remember { mutableStateOf("") }
            Header(title)
            OutlinedTextField(filter, { filter = it }, singleLine = true, label = { Text(stringResource(R.string.where_to)) }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium)
            ctos.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val places = help?.places.orEmpty().filter { it.label.contains(filter, ignoreCase = true) }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(places) { place ->
                    TileCard(Modifier.fillMaxWidth(), onClick = { onSend(place.id, null) }) {
                        Text(place.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
                    }
                }
            }
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.cancel)) }
        }
        CtosStep.TYPE -> {
            var text by remember { mutableStateOf("") }
            Header(title)
            ctos.by?.let { Text(stringResource(R.string.signed_in_as, it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            OutlinedTextField(
                text,
                { text = it.take(CTOS_TEXT_MAX) },
                label = { Text(stringResource(if (ctos.kind == CtosKinds.ASK) R.string.your_question else R.string.what_you_need)) },
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp),
                shape = MaterialTheme.shapes.medium,
            )
            ctos.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = { onSend(null, text) }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.send)) }
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.cancel)) }
        }
    }
}

/** A call in progress: ringing the other terminal, being rung, connecting, or talking. Takes the whole screen so nobody misses it. */
@Composable
fun CallScreen(call: CallSession, onNeedMicrophone: () -> Unit, onAnswer: () -> Unit, onDecline: () -> Unit, onHangUp: () -> Unit) {
    // Asked while it rings, so the answer is not held up by a dialog the first time.
    LaunchedEffect(call.phase) { if (call.phase == CallPhase.INCOMING) onNeedMicrophone() }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(call.phase) {
        seconds = 0
        while (call.phase == CallPhase.ACTIVE) {
            delay(1_000)
            seconds++
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(call.peer, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            when (call.phase) {
                CallPhase.CALLING -> {
                    Text(stringResource(R.string.calling), fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onHangUp, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                }
                CallPhase.INCOMING -> {
                    Text(stringResource(R.string.intercom_call), fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.mic_only_if_answer), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onAnswer, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.answer), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                    OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.decline), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                }
                CallPhase.CONNECTING -> Text(stringResource(R.string.connecting), fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CallPhase.ACTIVE -> {
                    Text(stringResource(R.string.intercom_timer, seconds / 60, seconds % 60), fontSize = 22.sp)
                    Button(
                        onClick = onHangUp,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.hang_up), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                }
            }
        }
    }
}

/**
 * Shown to a person whose card the server accepted for announcements. "Go on air" asks the server, and the microphone opens only
 * when it agrees. This terminal never plays the voice back (the server leaves it out), so there is no howl.
 */
@Composable
fun AnnouncerScreen(name: String, intercom: IntercomState, onGoOnAir: () -> Unit, onGoOffAir: () -> Unit, onClose: () -> Unit) {
    var touches by remember { mutableIntStateOf(0) }
    // Never closes under someone who is speaking.
    LaunchedEffect(touches, intercom.onAir) {
        if (intercom.onAir) return@LaunchedEffect
        delay(ANNOUNCER_IDLE_CLOSE_MS)
        onClose()
    }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(intercom.onAir) {
        seconds = 0
        while (intercom.onAir) {
            delay(1_000)
            seconds++
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        touches++
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.announcement), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
            if (intercom.onAir) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                    Text(stringResource(R.string.on_air_timer, seconds / 60, seconds % 60), fontSize = 22.sp)
                }
                Text(pluralStringResource(R.plurals.speaking_to, intercom.screens, intercom.screens), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = onGoOffAir,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.stop), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp)) }
            } else {
                Text(stringResource(R.string.announce_instructions), fontSize = 16.sp)
                intercom.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onGoOnAir, enabled = !intercom.starting, modifier = Modifier.fillMaxWidth()) {
                    Text(if (intercom.starting) stringResource(R.string.connecting) else stringResource(R.string.go_on_air), fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
            }
        }
    }
}
