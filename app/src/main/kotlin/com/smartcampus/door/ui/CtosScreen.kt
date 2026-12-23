package com.smartcampus.door.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.smartcampus.door.R
import com.smartcampus.door.core.protocol.CtosScreen
import com.smartcampus.door.core.protocol.CtosScreenKinds

private val CtosBlue = Color(0xFF7F9BFF)
private val CtosRed = Color(0xFFFF2D3F)
private val CtosInk = Color(0xFF0A0F1C)
private val CtosEmergencyInk = Color(0xFF0C0509)

/**
 * A screen of ctOS over the whole door screen: the name of the tab and the ctOS logo at the top right, a page below with the
 * words and what an AI drew on it. Everything is drawn as data, nothing is loaded from the screen's content. An emergency of
 * ctOS is red; anything else is the blue of ctOS.
 */
@Composable
internal fun CtosScreenFull(screen: CtosScreen, frame: ByteArray? = null, mediaFile: java.io.File? = null) {
    val emergency = screen.kind == CtosScreenKinds.EMERGENCY
    val accent = if (emergency) CtosRed else CtosBlue
    BoxWithConstraints(Modifier.fillMaxSize().background(if (emergency) CtosEmergencyInk else CtosInk)) {
        val s = Scale(minOf(maxWidth, maxHeight), LocalDensity.current)
        // The backdrop of the screens of the robot (the Buddy): a faint grid, scan lines, a glow along the top and the bottom, a
        // ruler down both sides, a thin frame and a bracket in each corner. Drawn once, it does not move.
        Canvas(Modifier.fillMaxSize()) { hudBackdrop(accent, s.dp(6f).toPx()) }
        // A picture, a video or the latest picture of a live source, under everything else.
        CtosPicture(screen, frame, mediaFile, accent, s)
        // What the AI drew: points are shares of the whole screen.
        Canvas(Modifier.fillMaxSize()) {
            for (stroke in screen.strokes) {
                val points = stroke.points.filter { it.size >= 2 }
                if (points.isEmpty()) continue
                val color = runCatching { Color(android.graphics.Color.parseColor(stroke.color)) }.getOrDefault(Color.White)
                val path = Path().apply {
                    moveTo(points[0][0].coerceIn(0f, 1f) * size.width, points[0][1].coerceIn(0f, 1f) * size.height)
                    for (p in points.drop(1)) lineTo(p[0].coerceIn(0f, 1f) * size.width, p[1].coerceIn(0f, 1f) * size.height)
                }
                drawPath(path, color, style = Stroke(width = stroke.width.coerceIn(1f, 16f) * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Column(Modifier.fillMaxSize().padding(s.dp(4f)), horizontalAlignment = Alignment.CenterHorizontally) {
            // The tab and the logo, at the top right.
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    drawLine(accent, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.5f * density)
                }.padding(bottom = s.dp(1.2f)),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    screen.tab.uppercase(), color = accent, fontSize = s.sp(3.4f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = s.sp(0.6f),
                    maxLines = 1, modifier = Modifier.padding(end = s.dp(2.5f)),
                )
                Image(painterResource(R.drawable.ctos_wordmark), "ctOS", Modifier.height(s.dp(7f)), colorFilter = ColorFilter.tint(accent), contentScale = ContentScale.Fit)
            }
            screen.header?.let { header ->
                // Who or what this is, and where it is on the map, at the upper left over the picture.
                Column(
                    Modifier.align(Alignment.Start).padding(top = s.dp(2f)).background(Color(0xC705080F)).drawBehind {
                        drawLine(CtosRed, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 3f * density)
                    }.padding(horizontal = s.dp(2.5f), vertical = s.dp(1.2f)),
                ) {
                    Text(header.name.uppercase(), color = Color.White, fontSize = s.sp(3.8f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = s.sp(0.4f), maxLines = 1)
                    header.info?.let { Text(it, color = Color(0xFFAEB8BF), fontSize = s.sp(2.8f), fontFamily = FontFamily.Monospace, maxLines = 1) }
                    header.location?.let { Text(it, color = Color(0xFF7FD1FF), fontSize = s.sp(2.8f), fontFamily = FontFamily.Monospace, maxLines = 1) }
                }
            }
            if (screen.title != null || screen.lines.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = if (emergency) Alignment.CenterHorizontally else Alignment.Start,
                    verticalArrangement = if (emergency) Arrangement.Center else Arrangement.Top,
                ) {
                    screen.title?.let {
                        val icon = when {
                            !emergency -> null
                            screen.alarm == "lockdown" -> R.drawable.ic_ctos_lock
                            screen.alarm == "shutdown" -> R.drawable.ic_ctos_link_off
                            else -> null
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.padding(top = s.dp(3f), bottom = s.dp(2f))) {
                            // The icon on each side of the title, as on the robot: a padlock for the lockdown, a cut chain for the isolation.
                            icon?.let { Image(painterResource(it), null, Modifier.size(s.dp(9f)), colorFilter = ColorFilter.tint(accent)) }
                            Text(it, color = Color.White, fontSize = s.sp(if (emergency) 9f else 6.5f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                                letterSpacing = s.sp(if (emergency) 1.2f else 0.8f), textAlign = if (emergency) TextAlign.Center else TextAlign.Start,
                                modifier = Modifier.padding(horizontal = if (icon != null) s.dp(2.5f) else 0.dp))
                            icon?.let { Image(painterResource(it), null, Modifier.size(s.dp(9f)), colorFilter = ColorFilter.tint(accent)) }
                        }
                    }
                    screen.lines.forEachIndexed { index, line ->
                        // The first line of an emergency sits in a red box between two slashes, the others are dimmer, as on the robot.
                        val first = emergency && index == 0
                        val modifier = if (first) {
                            Modifier.padding(vertical = s.dp(1.4f)).background(accent.copy(alpha = 0.2f)).border(1.5.dp, accent).padding(horizontal = s.dp(3f), vertical = s.dp(1f))
                        } else Modifier.padding(vertical = s.dp(0.8f))
                        Text(
                            if (first) buildAnnotatedString {
                                withStyle(SpanStyle(color = accent)) { append("// ") }
                                append(line)
                                withStyle(SpanStyle(color = accent)) { append(" //") }
                            } else AnnotatedString(line),
                            color = if (!emergency) Color(0xFFC4CDE4) else if (first) Color.White else Color(0xFFC9A3A9),
                            fontSize = s.sp(if (first) 4.4f else 3.8f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = s.sp(0.3f),
                            textAlign = if (emergency) TextAlign.Center else TextAlign.Start, modifier = modifier,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The picture a screen carries: a file (a picture), the latest JPEG of a live source, or nothing yet. A video file is not played
 * on a door unit, which has no player of its own: it says so rather than show a black box.
 */
@Composable
private fun CtosPicture(screen: CtosScreen, frame: ByteArray?, mediaFile: java.io.File?, accent: Color, s: Scale) {
    val bitmap = androidx.compose.runtime.remember(screen.screenId, frame, mediaFile) {
        runCatching {
            when {
                screen.kind == CtosScreenKinds.LIVE && frame != null -> android.graphics.BitmapFactory.decodeByteArray(frame, 0, frame.size)
                screen.kind == CtosScreenKinds.IMAGE && mediaFile != null -> android.graphics.BitmapFactory.decodeFile(mediaFile.path)
                else -> null
            }?.asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        return
    }
    val waiting = when (screen.kind) {
        CtosScreenKinds.LIVE -> stringResource(R.string.waiting_picture)
        CtosScreenKinds.IMAGE -> if (screen.media != null) stringResource(R.string.loading_picture) else null
        CtosScreenKinds.VIDEO -> stringResource(R.string.no_video)
        else -> null
    } ?: return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(waiting.uppercase(), color = accent.copy(alpha = 0.7f), fontSize = s.sp(3.2f), fontFamily = FontFamily.Monospace, letterSpacing = s.sp(0.5f))
    }
}

/** The backdrop of the emergency screens of the robot, drawn at the size of the screen: grid, scan lines, glow, rulers, frame, brackets. */
private fun DrawScope.hudBackdrop(accent: Color, cell: Float) {
    val px = density
    var x = cell
    while (x < size.width) { drawLine(accent.copy(alpha = 0.08f), Offset(x, 0f), Offset(x, size.height), strokeWidth = px); x += cell }
    var y = cell
    while (y < size.height) { drawLine(accent.copy(alpha = 0.08f), Offset(0f, y), Offset(size.width, y), strokeWidth = px); y += cell }
    y = 0f
    while (y < size.height) { drawLine(Color.Black.copy(alpha = 0.08f), Offset(0f, y), Offset(size.width, y), strokeWidth = px); y += 3 * px }
    val glow = 56 * px
    drawRect(Brush.verticalGradient(listOf(accent.copy(alpha = 0.33f), Color.Transparent), 0f, glow), size = Size(size.width, glow))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.33f)), size.height - glow, size.height), topLeft = Offset(0f, size.height - glow), size = Size(size.width, glow))
    var ruler = 40 * px
    var index = 0
    while (ruler < size.height - 40 * px) {
        val tick = if (index % 5 == 0) 9 * px else 4 * px
        drawLine(accent.copy(alpha = 0.6f), Offset(0f, ruler), Offset(tick, ruler), strokeWidth = px)
        drawLine(accent.copy(alpha = 0.6f), Offset(size.width, ruler), Offset(size.width - tick, ruler), strokeWidth = px)
        ruler += 8 * px
        index++
    }
    drawRect(accent.copy(alpha = 0.2f), topLeft = Offset(5 * px, 5 * px), size = Size(size.width - 10 * px, size.height - 10 * px), style = Stroke(px))
    val inset = 8 * px
    val arm = 22 * px
    val line = 2.5f * px
    for ((cx, dx) in listOf(inset to arm, size.width - inset to -arm)) {
        for ((cy, dy) in listOf(inset to arm, size.height - inset to -arm)) {
            drawLine(accent, Offset(cx, cy), Offset(cx + dx, cy), strokeWidth = line)
            drawLine(accent, Offset(cx, cy), Offset(cx, cy + dy), strokeWidth = line)
        }
    }
}
