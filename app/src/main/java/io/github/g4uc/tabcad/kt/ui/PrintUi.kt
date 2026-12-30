package io.github.g4uc.tabcad.kt.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.PrintPick
import io.github.g4uc.tabcad.kt.PrintSetup
import io.github.g4uc.tabcad.kt.PrintShow
import io.github.g4uc.tabcad.kt.PrintStudio
import io.github.g4uc.tabcad.kt.PrintWay
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.tr
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Three digits say all that an estimate can say. */
private fun rough(v: Double): String {
    if (!v.isFinite()) return "0"
    val digits = if (abs(v) >= 100) 0 else if (abs(v) >= 10) 1 else 2
    val by = 10.0.pow(digits)
    val text = java.math.BigDecimal((v * by).roundToInt() / by).setScale(digits, java.math.RoundingMode.HALF_UP)
    return Texts.typed((if (digits == 0) text else text.stripTrailingZeros()).toPlainString())
}
private fun newtons(v: Double) = if (v >= 1e5) "> 100 kN" else if (v >= 1e4) "${rough(v / 1000)} kN" else "${rough(v)} N"
private fun millimetres(v: Double) = if (v > 0 && v < 0.01) "< ${Texts.typed("0.01")} mm" else "${rough(v)} mm"
private fun kilos(v: Double) = if (v >= 1e5) "" else if (v < PrintSetup.GRAVITY) "${rough(v / PrintSetup.GRAVITY * 1000)} g" else "${rough(v / PrintSetup.GRAVITY)} kg"

/** A name and a menu with the choices */
@Composable
private fun <T> Pick(name: String, options: List<Pair<T, String>>, now: T, onChange: (T) -> Unit) {
    val c = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val title = options.firstOrNull { it.first == now }?.second.orEmpty()
    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.width(84.dp).padding(end = 4.dp), fit = true)
        Box(Modifier.weight(1f)) {
            Pressable({ open = true }, Modifier.fillMaxWidth().height(34.dp), idle = c.raised, border = if (open) c.accent else c.line, hint = "$name: $title") {
                Label(title, Modifier.align(Alignment.CenterStart).padding(start = 10.dp, end = 26.dp), fit = true)
                Glyph("down", c.dim, c.dim, 18.dp, Modifier.align(Alignment.CenterEnd).padding(end = 0.dp).then(Modifier.at((-4).dp, 0.dp)))
            }
            MenuPopup(open, { open = false }) { for ((value, text) in options) PictureItem(text, true, null, value == now) { open = false; onChange(value) } }
        }
    }
}

@Composable
private fun Title(text: String) = Label(text, Modifier.padding(start = 12.dp, top = 10.dp), 11, LocalPalette.current.dim, bold = true)

/** Which faces: a tap on it begins and ends the choice of them. */
@Composable
private fun Faces(work: Workspace, print: PrintStudio, pick: PrintPick, name: String, usual: String, count: Int) {
    val c = LocalPalette.current
    val on = print.pick == pick
    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.width(84.dp).padding(end = 4.dp), fit = true)
        Pressable({ work.printPick(if (on) null else pick) }, Modifier.weight(1f).height(34.dp), lit = on, idle = c.raised, border = if (on) c.accent else c.line, hint = name) {
            Label(if (count == 0) if (on) tr("Tap faces") else usual else if (count == 1) tr("1 face") else tr("{0} faces", count), Modifier.align(Alignment.CenterStart).padding(start = 10.dp, end = if (count > 0) 34.dp else 8.dp), fit = true)
            if (count > 0) IconButton("close", tr("Back to the usual face"), { work.printFaces(pick, emptyList()) }, Modifier.align(Alignment.CenterEnd), size = 32.dp)
        }
    }
}

/** What is printed and what pushes on it. [ways]: there is no room for a table below the part, so the window has a second page with the orientations. */
@Composable
fun PrintWindow(work: Workspace, print: PrintStudio, ways: Boolean, modifier: Modifier) {
    val focus = LocalFocusManager.current
    var page by rememberSaveable { mutableStateOf(false) }
    val s = print.setup
    BackHandler { if (print.pick != null) work.printPick(null) else work.closePrint() }
    Panel(modifier.width(262.dp)) {
        Heading(tr("3D PRINT"))
        if (ways) Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
            DialogButton(tr("Setup"), { page = false }, Modifier.weight(1f), primary = !page)
            DialogButton(tr("Orientation"), { page = true }, Modifier.weight(1f), primary = page)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (ways && page) { WayRows(work, print, true); return@Column }
            Title(tr("PRINT"))
            Pick(tr("Material"), PrintSetup.MATERIALS.mapIndexed { i, t -> i to t }, s.material) { work.printSetup(s.copy(material = it)) }
            Pick(tr("Nozzle"), PrintSetup.NOZZLES.keys.map { it to Texts.typed("%.1f".format(java.util.Locale.ROOT, it)) + " mm" }, s.nozzle) { work.printSetup(s.withNozzle(it)) }
            Pick(tr("Layer"), PrintSetup.NOZZLES.getValue(s.nozzle).map { it to Texts.typed("%.2f".format(java.util.Locale.ROOT, it)) + " mm" }, s.layer) { work.printSetup(s.copy(layer = it)) }
            Pick(tr("Walls"), PrintSetup.WALLS.map { it to it.toString() }, s.walls) { work.printSetup(s.copy(walls = it)) }
            Pick(tr("Infill"), PrintSetup.INFILLS.mapIndexed { i, t -> i to tr(t) }, s.infill) { work.printSetup(s.copy(infill = it)) }
            var density by remember(s.density) { mutableStateOf(s.density) }
            Label(tr("Infill density: {0} %", density), Modifier.padding(start = 12.dp, top = 8.dp))
            Slider(density.toFloat(), 5f..100f, tr("Infill density"), { work.printSetup(print.setup.copy(density = density)) }) { density = (it / 5).roundToInt() * 5 }
            Title(tr("LOAD"))
            var force by remember(print) { mutableStateOf(s.force) }
            fun enter() { val next = print.setup.copy(force = force.trim().replace(',', '.')); if (next.newtons > 0) work.printSetup(next) else force = print.setup.force }
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Label(tr("Force"), Modifier.width(78.dp), fit = true)
                ValueField(force, { force = it; val next = print.setup.copy(force = it.trim().replace(',', '.')); if (next.newtons > 0) work.printSetup(next) }, tr("Force"), Modifier.weight(1f), wrong = print.setup.copy(force = force).newtons <= 0) { enter(); focus.clearFocus() }
                Units(print.setup.unit) { work.printSetup(print.setup.copy(unit = it)) }
            }
            val now = print.now
            val from = now?.wayOf(s.push) ?: 0
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) { Label(tr("Direction"), Modifier.width(84.dp).padding(end = 4.dp), fit = true); Label(if (from < 0) tr("At an angle") else tr(PrintSetup.WAYS[from].first), Modifier.weight(1f).padding(start = 10.dp), bold = true, fit = true) }
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp)) {
                PrintSetup.WAYS.forEachIndexed { i, (name, glyph, way) -> IconButton(glyph, tr(name), { work.printSetup(print.setup.copy(push = now?.ofPart(way) ?: way)) }, lit = i == from, size = 39.dp) }
            }
            // The highest and the lowest faces are meant as the part is modelled, but they are called by where they are now
            fun side(up: Double) = (now?.wayOf(listOf(0.0, 0.0, -up)) ?: if (up > 0) 0 else 1).let { if (it < 0) tr("At an angle") else tr(PrintSetup.SIDES[it]) }
            Faces(work, print, PrintPick.Loaded, tr("Force on"), side(1.0), print.loaded.size)
            Faces(work, print, PrintPick.Held, tr("Held at"), side(-1.0), print.held.size)
            Label(tr("The red arrow on the part shows the force. It stays with the part when you turn it."), Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), 11, LocalPalette.current.dim, lines = 4)
        }
    }
}
@Composable
private fun Units(now: String, onChange: (String) -> Unit) {
    val c = LocalPalette.current
    Row(Modifier.background(c.raised, Rounded).border(1.dp, c.line, Rounded)) {
        for ((unit, _) in PrintSetup.UNITS) Pressable({ onChange(unit) }, Modifier.size(30.dp, 34.dp), idle = if (unit == now) c.accent else c.raised, hint = tr("Force in {0}", unit)) { Label(unit, size = 12, color = if (unit == now) c.onAccent else c.text, bold = unit == now) }
    }
}

private val RAMP = Brush.horizontalGradient(listOf(Color(0xFF2B6FD6), Color(0xFF25B5A5), Color(0xFF7AC142), Color(0xFFF3C21B), Color(0xFFE2401F)))

/** The result for the orientation on the plate */
@Composable
fun PrintResult(print: PrintStudio, modifier: Modifier) {
    val c = LocalPalette.current
    val now = print.now ?: return
    Panel(modifier.width(216.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(now.name, Modifier.weight(1f), bold = true)
                if (print.working) Label(tr("Working…"), size = 11, color = c.dim)
                IconButton("left", tr("Hide the result"), { print.resultOpen = false }, size = 30.dp)
            }
            val problem = print.problem
            if (problem != null) LongLabel(problem, color = c.warning, lines = 3)
            else if (now.holds > 0) {
                val times = now.holds / print.setup.newtons.coerceAtLeast(1e-9)
                Fact(tr("Holds about"), newtons(now.holds), true)
                kilos(now.holds).let { if (it.isNotEmpty()) Fact("", it) }
                Fact(tr("Safety"), if (times >= 100) "> 100×" else "${rough(times)}×", color = if (times < 1) c.warning else c.text)
                Fact(tr("Bends"), millimetres(print.bend))
                Fact(tr("Part"), "${rough(print.grams)} g")
                Fact(tr("Supports"), "${rough(now.supports)} g")
                if (times < 1) LongLabel(tr("It breaks under this force."), color = c.warning, lines = 2)
            }
            if (problem == null && print.show != PrintShow.Plain) {
                Spacer(Modifier.height(4.dp))
                if (print.show == PrintShow.Weak) Row(verticalAlignment = Alignment.CenterVertically) { Spacer(Modifier.size(14.dp).background(if (print.setup.newtons >= now.holds) Color(0xFFE2401F) else Color(0xFFF3C21B), Rounded)); Label(tr("Breaks first"), Modifier.padding(start = 6.dp), 12) }
                else {
                    if (print.show == PrintShow.Stress) Label(tr("{0} % of the strength", rough(100 * print.setup.newtons / now.holds.coerceAtLeast(1e-9))), size = 12, fit = true)
                    Spacer(Modifier.fillMaxWidth().height(10.dp).background(RAMP, Rounded))
                    Row {
                        // The colours stand for the same values whatever the force is, so they change with it; the middle one is a quarter
                        fun at(part: Double) = if (print.show == PrintShow.Bend) millimetres(print.bendMost * part) else "${rough(100 * part)} %"
                        Label("0", Modifier.weight(1f), 11, c.dim)
                        Label(at(0.25), Modifier.weight(1f), 11, c.dim, align = TextAlign.Center, fit = true)
                        Label(at(1.0), Modifier.weight(1f), 11, c.dim, align = TextAlign.End, fit = true)
                    }
                    if (print.show == PrintShow.Bend) Label(tr("Drawn larger than it is"), size = 11, color = c.dim)
                }
            }
            Label(tr("An estimate. Real prints differ."), Modifier.padding(top = 2.dp), 10, c.dim, fit = true)
        }
    }
}
@Composable
private fun Fact(name: String, value: String, bold: Boolean = false, color: Color = LocalPalette.current.text) = Row {
    Label(name, Modifier.weight(1f), color = LocalPalette.current.dim)
    Label(value, color = color, bold = bold)
}

/** The orientations below the part, on a screen that has room for them. Its heading hides it into the left edge. */
@Composable
fun PrintTable(work: Workspace, print: PrintStudio, modifier: Modifier) {
    val c = LocalPalette.current
    Panel(modifier) {
        Pressable({ print.tableOpen = false }, Modifier.fillMaxWidth().height(32.dp), idle = c.bar, hint = tr("Hide the orientations")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("Orientation"), Modifier.weight(1.5f), 12, bold = true)
                Label(tr("Supports"), Modifier.weight(1f), 12, c.dim, align = TextAlign.End)
                Label(tr("Strength"), Modifier.weight(1f), 12, c.dim, align = TextAlign.End)
                Label(tr("Rating"), Modifier.weight(1.2f), 12, c.dim, align = TextAlign.Center)
                Glyph("left", c.dim, c.dim, 18.dp)
            }
        }
        Column(Modifier.heightIn(max = 134.dp).verticalScroll(rememberScrollState())) { WayRows(work, print, false) }
    }
}
/** Whether the strength is there and belongs to the load that is entered */
private fun held(print: PrintStudio, w: PrintWay) = print.problem == null && w.holds > 0
@Composable
private fun WayRows(work: Workspace, print: PrintStudio, narrow: Boolean) {
    val c = LocalPalette.current
    for (w in print.ways) {
        val lit = w.key == print.chosen
        Pressable({ work.printChoose(w.key) }, Modifier.fillMaxWidth().height(if (narrow) 54.dp else 38.dp), lit = lit, hint = w.name) {
            if (narrow) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { WayName(print, w, Modifier.weight(1f)); Rating(w, Modifier.width(64.dp)) }
                Label("${tr("Supports")} ${rough(w.supports)} g${if (held(print, w)) ", ${newtons(w.holds)}" else ""}", size = 12, color = c.dim, fit = true)
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                WayName(print, w, Modifier.weight(1.5f))
                Label("${rough(w.supports)} g", Modifier.weight(1f), align = TextAlign.End)
                Label(if (held(print, w)) newtons(w.holds) else "", Modifier.weight(1f), align = TextAlign.End)
                Rating(w, Modifier.weight(1.2f).padding(start = 16.dp, end = 26.dp))
            }
        }
    }
}
@Composable
private fun WayName(print: PrintStudio, w: PrintWay, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    val c = LocalPalette.current
    Label(w.name, bold = w.key == print.chosen, fit = true)
    if (w === print.best) Label(tr("best"), Modifier.padding(start = 8.dp), 11, c.accent, bold = true)
}
@Composable
private fun Rating(w: PrintWay, modifier: Modifier) {
    val c = LocalPalette.current
    val part = w.score.toFloat().coerceIn(0.02f, 1f)
    Row(modifier.height(8.dp).background(c.line, Rounded)) {
        Spacer(Modifier.weight(part).height(8.dp).background(c.accent, Rounded))
        if (part < 1f) Spacer(Modifier.weight(1f - part))
    }
}
