package io.github.g4uc.tabcad.kt.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as Extent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.Measured
import io.github.g4uc.tabcad.kt.Native
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.core
import io.github.g4uc.tabcad.kt.tr
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Results of Measure, in the place where commands have their window. */
@Composable
fun MeasureWindow(work: Workspace, modifier: Modifier) {
    val c = LocalPalette.current
    BackHandler(onBack = work::closeMeasure)
    Panel(modifier.width(286.dp)) {
        Heading(tr("MEASURE"))
        val rows = work.measured?.rows.orEmpty()
        Scrolled(380.dp) {
            for ((label, value) in rows) {
                if (value.isEmpty()) Label(core(label), Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp), 12, c.accent, bold = true)
                else Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 5.dp), Arrangement.SpaceBetween) {
                    Label(core(label), color = c.dim)
                    Label(core(value), bold = label == "Distance")
                }
            }
            val hint = when {
                rows.isEmpty() -> tr("Tap a face, an edge, a corner or a part of a sketch.")
                work.scene.selected.size == 1 -> tr("Tap a second item for the distance and the angle between them.")
                else -> tr("The next tap starts again. Hold a finger on the screen to add up more items.")
            }
            Label(hint, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 11, c.dim, lines = 3)
        }
        Row(Modifier.align(Alignment.End).padding(12.dp), Arrangement.spacedBy(8.dp)) {
            DialogButton(tr("Clear"), work.scene::clearSelection, enabled = rows.isNotEmpty())
            DialogButton(tr("Close"), work::closeMeasure, primary = true)
        }
    }
}

/** The sizes of the chosen items, which stay over the part: every kind has its own colour, and no value lies over another one. */
@Composable
fun SizesOnPart(work: Workspace) {
    val found = work.sizes ?: return
    if (!work.sizesSeen || work.scene.frame < 0) return
    val c = LocalPalette.current
    val all = found.lines.map { it to c.warning } + found.sizes.map { it to if (c.contrast) c.text else sizeInk(it.value, c.dark) }
    if (all.isEmpty()) return
    val see = FloatArray(5)
    fun seen(at: DoubleArray, i: Int): Offset { Native.viewSee(work.scene.handle, doubleArrayOf(at[i], at[i + 1], at[i + 2], 0.0, 0.0, 1.0), see); return Offset(see[0], see[1]) }
    val lines = all.map { (line, ink) -> Triple(seen(line.at, 0), seen(line.at, 3), ink) }
    val arcs = arcsOf(all.map { it.first }, ::seen)
    val spots = spotsOf(arcs, all.map { it.first.value }, lines.map { it.first })
    val taken = ArrayList<Rect>()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) {
            for ((i, s) in lines.withIndex()) {
                val a = Offset(s.first.x.dp.toPx(), s.first.y.dp.toPx())
                val b = Offset(s.second.x.dp.toPx(), s.second.y.dp.toPx())
                if (drawAngle(arcs[i], a, s.third) || drawRadius(all[i].first.value, a, b, s.third)) continue
                drawCircle(s.third, 3.5.dp.toPx(), a)
                if (a == b) continue
                drawLine(s.third, a, b, 2.5.dp.toPx(), StrokeCap.Round, if (i < found.lines.size) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())) else null)
                drawCircle(s.third, 3.5.dp.toPx(), b)
            }
        }
        for ((i, s) in lines.withIndex()) {
            val value = all[i].first.value
            val (a, b, ink) = s
            val wide = 18f + value.length * 8f
            var box = Rect(Offset((a.x + b.x) / 2 - wide / 2, (a.y + b.y) / 2 - 30f), Extent(wide, 26f))
            besides(arcs[i], value, a, b, wide)?.let { box = Rect(Offset(it.x - wide / 2, it.y - 13f), Extent(wide, 26f)) }
            box = freePlace(box, spots[i], taken, spots)
            taken += box
            Box(Modifier.at(box.left.dp, box.top.dp).background(c.panel, Rounded).border(1.5.dp, ink, Rounded)) { Label(value, Modifier.padding(8.dp, 4.dp), 13, bold = true) }
        }
    }
}
/** The arc of every angle on the screen, in dp; more of them at one corner lie outside each other. */
private fun arcsOf(all: List<Measured.Line>, seen: (DoubleArray, Int) -> Offset): List<List<Offset>?> {
    val corners = ArrayList<Offset>()
    return all.map { line ->
        if (!line.turns) return@map null
        val at = line.at
        fun way(turn: Double, far: Double) = DoubleArray(3) { at[it] + far * (cos(turn) * at[6 + it] + sin(turn) * at[9 + it]) }
        val corner = seen(at, 0)
        val scale = listOf(0.0, PI / 2).maxOf { (seen(way(it, at[13] / 100), 0) - corner).getDistance() } * 100 / at[13] // dp in one mm
        if (scale < 1e-6) return@map null
        val before = corners.count { (it - corner).getDistance() < 12f }
        corners += corner
        val far = minOf((46.0 + 34 * before) / scale, at[13] * minOf(0.6 + 0.2 * before, 0.95))
        val steps = maxOf(8, (at[12] * 16).toInt())
        List(steps + 1) { seen(way(at[12] * it / steps, far), 0) }
    }
}
/** An arc from one side of the angle to the other one, and both sides up to it. */
private fun DrawScope.drawAngle(arc: List<Offset>?, corner: Offset, ink: Color): Boolean {
    if (arc == null) return false
    val path = Path()
    for ((k, p) in arc.withIndex()) if (k == 0) path.moveTo(p.x.dp.toPx(), p.y.dp.toPx()) else path.lineTo(p.x.dp.toPx(), p.y.dp.toPx())
    drawPath(path, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    for (end in listOf(arc.first(), arc.last())) drawLine(ink.copy(alpha = 0.6f), corner, Offset(end.x.dp.toPx(), end.y.dp.toPx()), 1.5.dp.toPx())
    return true
}
/** A cross in the center, and an arrow at the arc. */
private fun DrawScope.drawRadius(value: String, a: Offset, b: Offset, ink: Color): Boolean {
    if (!value.startsWith("R ") || a == b) return false
    val r = 5.dp.toPx()
    drawLine(ink, a - Offset(r, 0f), a + Offset(r, 0f), 2.dp.toPx())
    drawLine(ink, a - Offset(0f, r), a + Offset(0f, r), 2.dp.toPx())
    drawLine(ink, a, b, 2.dp.toPx(), StrokeCap.Round)
    val long = (b - a).getDistance()
    if (long > 1) {
        val on = (b - a) / long * 10.dp.toPx()
        val off = Offset(-on.y, on.x) * 0.4f
        drawPath(Path().apply { moveTo(b.x, b.y); (b - on + off).let { lineTo(it.x, it.y) }; (b - on - off).let { lineTo(it.x, it.y) }; close() }, ink)
    }
    return true
}
/** Where the middle of the value of an angle or a radius belongs: in the arc, or on the line near the arrow; right behind them when it would hide them. */
private fun besides(arc: List<Offset>?, value: String, a: Offset, b: Offset, wide: Float): Offset? {
    val radius = value.startsWith("R ") && a != b
    if (arc == null && !radius) return null
    val end = arc?.let { it[it.size / 2] } ?: b
    val long = (end - a).getDistance()
    if (if (arc != null) !small(arc, wide) else long > wide + 40) return if (arc != null) end else a + (b - a) * 0.7f
    val way = if (long > 0.5f) (end - a) / long else Offset(0f, -1f)
    return end + way * (minOf(wide / 2 / maxOf(abs(way.x), 0.01f), 13f / maxOf(abs(way.y), 0.01f)) + 6f)
}
/** Does a value that lies in this arc hide it? */
private fun small(arc: List<Offset>, wide: Float) = (arc.last() - arc.first()).getDistance() < wide + 24
/** What small arcs take with their corners: a value there would hide them. */
private fun spotsOf(arcs: List<List<Offset>?>, values: List<String>, corners: List<Offset>): List<Rect?> = arcs.mapIndexed { i, arc ->
    if (arc == null || !small(arc, 18f + values[i].length * 8f)) null
    else (arc + corners[i]).let { all -> Rect(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y }).inflate(3f) }
}
/** The nearest place for a value that hides no other value and no small arc: of its own arc [spot] also beside it, then under it or over it. */
private fun freePlace(box: Rect, spot: Rect?, taken: List<Rect>, spots: List<Rect?>): Rect {
    fun free(place: Rect) = taken.none { it.overlaps(place) } && spots.none { it != null && it.overlaps(place) }
    if (free(box)) return box
    if (spot != null) for (left in listOf(spot.left - box.width - 3f, spot.right + 3f)) Rect(Offset(left, spot.center.y - box.height / 2), box.size).let { if (free(it)) return it }
    for (step in 1 until 24) box.translate(0f, (step + 1) / 2 * (if (step % 2 == 1) 28f else -28f)).let { if (free(it)) return it }
    return box
}

/** Lengths are blue, radii and diameters violet, areas green, angles orange. */
private fun sizeInk(value: String, dark: Boolean) = when {
    value.startsWith("R ") || value.startsWith("Ø ") -> if (dark) Color(0xFFC79BFF) else Color(0xFF7B3FC4)
    value.endsWith("²") -> if (dark) Color(0xFF6FD08C) else Color(0xFF23813F)
    value.endsWith("°") -> if (dark) Color(0xFFFFB454) else Color(0xFFC46A00)
    else -> if (dark) Color(0xFF5DB4FF) else Color(0xFF1668C1)
}

/** The measured distances over the part, with their steps along the axes in the colours of these. */
@Composable
fun MeasuredLines(work: Workspace) {
    val found = work.measured ?: return
    val all = found.lines + found.ways + found.sizes
    if (!work.measuring || work.scene.frame < 0 || all.isEmpty()) return
    val c = LocalPalette.current
    val see = FloatArray(5)
    fun seen(at: DoubleArray, i: Int): Offset { Native.viewSee(work.scene.handle, doubleArrayOf(at[i], at[i + 1], at[i + 2], 0.0, 0.0, 1.0), see); return Offset(see[0], see[1]) }
    val shown = all.map { seen(it.at, 0) to seen(it.at, 3) }
    val arcs = arcsOf(all, ::seen)
    val spots = spotsOf(arcs, all.map { it.value }, shown.map { it.first })
    val steps = found.lines.size until found.lines.size + found.ways.size
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) {
            for ((i, s) in shown.withIndex()) {
                val a = Offset(s.first.x.dp.toPx(), s.first.y.dp.toPx())
                val b = Offset(s.second.x.dp.toPx(), s.second.y.dp.toPx())
                if (i > steps.last && (drawAngle(arcs[i], a, c.warning) || drawRadius(all[i].value, a, b, c.warning))) continue
                if (i > steps.last && a == b) continue // only its value is written there
                if (i in steps) { drawLine(axisInk(all[i].value, c.dark), a, b, 2.dp.toPx(), StrokeCap.Round); continue }
                drawLine(c.warning, a, b, 2.dp.toPx(), StrokeCap.Round, if (i == 0 || i > steps.last) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
                drawCircle(c.warning, 4.dp.toPx(), a)
                drawCircle(c.warning, 4.dp.toPx(), b)
            }
        }
        val taken = ArrayList<Rect>()
        for ((i, s) in shown.withIndex()) {
            val (a, b) = s
            val value = all[i].value
            if (i in steps && hypot(b.x - a.x, b.y - a.y) < 6f) continue // seen from its end, the window says it
            val long = hypot(b.x - a.x, b.y - a.y)
            val side = if (long > 1) Offset(-(b.y - a.y) / long, (b.x - a.x) / long) else Offset(0f, -1f)
            val wide = 18f + value.length * 8f
            val at = (if (i > steps.last) besides(arcs[i], value, a, b, wide) else null) ?: ((a + b) / 2f + side * (if (i == 0 || i > steps.last && found.lines.isEmpty() && i % 2 == 0) 20f else -20f))
            var box = Rect(Offset(at.x - wide / 2, at.y - 13f), Extent(wide, 26f))
            box = freePlace(box, spots[i], taken, spots)
            taken += box
            Box(Modifier.at(box.left.dp, box.top.dp).background(c.panel, Rounded).border(if (i in steps) 1.5.dp else 1.dp, if (i in steps) axisInk(value, c.dark) else c.line, Rounded)) { Label(value, Modifier.padding(8.dp, 4.dp), 13, bold = true) }
        }
    }
}
/** X is red, Y green and Z blue, as the axes of the view. */
private fun axisInk(value: String, dark: Boolean) = when (value[0]) {
    'X' -> if (dark) Color(0xFFFF7A70) else Color(0xFFC92A20)
    'Y' -> if (dark) Color(0xFF6FD08C) else Color(0xFF23813F)
    else -> if (dark) Color(0xFF5DB4FF) else Color(0xFF1668C1)
}
