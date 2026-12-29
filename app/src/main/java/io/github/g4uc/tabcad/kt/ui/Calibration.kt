package io.github.g4uc.tabcad.kt.ui

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.Glass
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace

internal val CALIBRATE get() = tr("Hold a ruler or a bank card against the screen, with its edge at 0. Drag the scale until it matches, or use - and +. Then Real Size can show a part as large as it is.")

/** A ruler on the glass that the user pulls until it is right. With [saves] a scale that is right from the start can be kept here; the instructions have Confirm for it. */
@Composable
internal fun Calibration(settings: Settings, saves: Boolean) {
    val c = LocalPalette.current
    val context = LocalContext.current
    val glass = remember(LocalConfiguration.current) { Glass.of(context) }
    var pulled by remember(glass) { mutableStateOf<Float?>(null) } // while a finger is on it; stored when it is lifted
    val now = pulled ?: settings.pxPerMm(glass)
    fun keep(px: Float?) { settings.measure(glass, px); trace("glass ${glass.name} ${settings.pxPerMm(glass)} of ${glass.pxPerMm}") }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val long = constraints.maxWidth > (Glass.CARD * 1.04f) * glass.pxPerMm // a small screen has room for the short side only
            val card = if (long) Glass.CARD else Glass.CARD_LOW
            val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
            Spacer(Modifier.fillMaxWidth().height(92.dp).background(c.bar, Rounded).border(1.dp, c.line, Rounded).clipToBounds().semantics { contentDescription = tr("Scale of the screen") }
                .pointerInput(glass) {
                    detectHorizontalDragGestures(onDragEnd = { pulled?.let(::keep); pulled = null }, onDragCancel = { pulled = null }) { change, by ->
                        change.consume()
                        val x = change.position.x
                        if (x - by > 40.dp.toPx() && x > 40.dp.toPx()) pulled = ((pulled ?: settings.pxPerMm(glass)) * x / (x - by)).coerceIn(glass.pxPerMm / 2, glass.pxPerMm * 2) // what is under the finger stays there; not from `now`, which is as old as the last frame
                    }
                }.drawBehind {
                    paint.color = c.text.toArgb()
                    paint.textSize = 11.dp.toPx()
                    val end = card * now
                    drawRect(c.accent.copy(alpha = 0.18f), Offset.Zero, Size(end, size.height))
                    var mm = 0
                    while (mm * now <= size.width) {
                        val x = mm * now
                        drawLine(c.text, Offset(x, 0f), Offset(x, (if (mm % 10 == 0) 26 else if (mm % 5 == 0) 18 else 11).dp.toPx()), 1.dp.toPx())
                        if (mm % 10 == 0) {
                            paint.textAlign = if (mm == 0) Paint.Align.LEFT else Paint.Align.CENTER
                            drawContext.canvas.nativeCanvas.drawText(if (mm == 0) "0 cm" else "${mm / 10}", if (mm == 0) 4.dp.toPx() else x, 40.dp.toPx(), paint)
                        }
                        ++mm
                    }
                    drawLine(c.accent, Offset(end, 0f), Offset(end, size.height), 2.dp.toPx())
                    paint.color = c.accent.toArgb()
                    paint.textAlign = Paint.Align.RIGHT
                    drawContext.canvas.nativeCanvas.drawText(if (long) tr("long side of a card") else tr("short side of a card"), end - 6.dp.toPx(), 78.dp.toPx(), paint)
                })
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Label(if (settings.isMeasured(glass)) tr("Calibrated") else tr("Not calibrated yet"), Modifier.weight(1f), 12, c.dim, lines = 2)
            IconButton("minus", tr("Shorter scale"), { keep(now * 0.997f) })
            IconButton("plus", tr("Longer scale"), { keep(now * 1.003f) })
            if (settings.isMeasured(glass)) DialogButton(tr("Reset"), { keep(null) }) else if (saves) DialogButton(tr("Save"), { keep(now) }, primary = true)
        }
    }
}
