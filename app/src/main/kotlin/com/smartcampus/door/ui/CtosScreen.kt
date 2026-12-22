package com.smartcampus.door.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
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
internal fun CtosScreenFull(screen: CtosScreen) {
    val emergency = screen.kind == CtosScreenKinds.EMERGENCY
    val accent = if (emergency) CtosRed else CtosBlue
    BoxWithConstraints(Modifier.fillMaxSize().background(if (emergency) CtosEmergencyInk else CtosInk)) {
        val s = Scale(minOf(maxWidth, maxHeight), LocalDensity.current)
        // The grid of the ctOS screens, drawn first so everything else is over it.
        Canvas(Modifier.fillMaxSize()) {
            val step = s.dp(6f).toPx()
            var x = step
            while (x < size.width) { drawLine(accent.copy(alpha = 0.08f), Offset(x, 0f), Offset(x, size.height)); x += step }
            var y = step
            while (y < size.height) { drawLine(accent.copy(alpha = 0.08f), Offset(0f, y), Offset(size.width, y)); y += step }
        }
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    screen.tab.uppercase(), color = Color.White, fontSize = s.sp(3.4f), fontWeight = FontWeight.Bold, letterSpacing = s.sp(0.4f),
                    maxLines = 1, modifier = Modifier.padding(end = s.dp(2.5f)),
                )
                Image(painterResource(R.drawable.ctos_wordmark), "ctOS", Modifier.height(s.dp(7f)), colorFilter = ColorFilter.tint(accent), contentScale = ContentScale.Fit)
            }
            if (screen.title != null || screen.lines.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = if (emergency) Alignment.CenterHorizontally else Alignment.Start,
                    verticalArrangement = if (emergency) Arrangement.Center else Arrangement.Top,
                ) {
                    screen.title?.let {
                        Text(it, color = Color.White, fontSize = s.sp(if (emergency) 11f else 7f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                            textAlign = if (emergency) TextAlign.Center else TextAlign.Start, modifier = Modifier.padding(top = s.dp(3f), bottom = s.dp(2f)))
                    }
                    for (line in screen.lines) {
                        Text(line, color = if (emergency) Color(0xFFFFB3BB) else Color(0xFFC4CDE4), fontSize = s.sp(if (emergency) 4.2f else 4f),
                            textAlign = if (emergency) TextAlign.Center else TextAlign.Start, modifier = Modifier.padding(vertical = s.dp(0.8f)))
                    }
                }
            }
        }
    }
}
