package io.github.g4uc.tabcad.kt.ui

import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.Glass
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace
import io.github.g4uc.tabcad.kt.treeStyle
import kotlin.math.cos
import kotlin.math.sin

/** One thing to learn. [picture] draws it at a time from 0 to 1 and has to be complete at 1: there it stays when Android shows no animations. null = the ruler for the screen. */
private class Lesson(val title: String, val text: String, val picture: (Stage.(Float) -> Unit)?)

/** What the user has to know, for the pen, the hand and the menu that the settings say */
private fun lessons(settings: Settings): List<Lesson> {
    val pen = settings.penMode
    val left = settings.leftHanded
    val button = settings.menuButton
    val menu = settings.menu
    return listOf(
        Lesson(tr("Turn"), tr("Drag one finger over the screen. The cube in the corner turns with your part: tap one of its sides to look from there.")) { turn(it) },
        Lesson(tr("Move and zoom"), tr(if (treeStyle) "Drag with two fingers to move, spread or pinch them to zoom. Fit in the bar over the part shows everything again." else "Drag with two fingers to move, spread or pinch them to zoom. Fit at the bottom shows everything again.") +
            if (pen) "" else " " + tr("In a sketch one finger draws, and two still move the view.")) { zoom(it) },
        Lesson(tr("Select"), if (pen) tr("The pen selects faces, edges and areas of a sketch. A finger selects only faces and areas, so it never catches a line by mistake.")
            else tr("Tap a face, an edge or an area of a sketch.")) { select(it, pen, left) },
        Lesson(tr("Select several"), if (pen) tr(if (left) "Hold a finger on the screen to the right of the pen, and tap with the pen. A second tap takes something away again." else "Hold a finger on the screen to the left of the pen, and tap with the pen. A second tap takes something away again.")
            else tr("Hold one finger on the screen and tap with another one. A second tap takes something away again.")) { several(it, pen, left) },
        Lesson(tr("Your commands"), (if (!button) tr("Hold the pen just above the screen and press its button. Your favourite commands appear around it.")
            else tr(if (treeStyle) "Tap Commands in the bar over the part. Your favourite commands appear in the middle." else "Tap Commands at the bottom. Your favourite commands appear in the middle.")) + " " + tr("Rest the pen above an icon, or hold a finger on it, to read what it does.") + " " + tr("A sketch has a menu of its own. Choose what is in them in Settings, Input.")) { commands(it, button, left, menu) },
        Lesson(tr("Sketch"), tr(if (pen) "Tap {0}, then a plane. Draw with the pen, and give exact sizes with {1}. {2} brings you back." else "Tap {0}, then a plane. Draw with one finger, and give exact sizes with {1}. {2} brings you back.", Command.Sketch.title, Command.Dimension.title, Command.Finish.title)) { sketch(it, pen, left) },
        Lesson(tr("Make it solid"), tr("Tap the area between the lines, then {0}. Pull the arrow or enter the distance, and tap OK.", Command.Extrude.title)) { extrude(it, pen, left) },
        Lesson(tr("Change it later"), tr(if (treeStyle) "Every step stands in the tree at the left. Tap one and choose Edit: everything after it follows." else "Every step stands in the timeline at the bottom. Tap one and choose Edit: everything after it follows.")) { change(it, pen, left) },
        Lesson(tr("Calibrate the screen"), "$CALIBRATE ${tr("You find this again in Settings, General.")}", null))
}

/** The instructions at the first start. They can be skipped up to the calibration of the screen, which has to be confirmed. */
@Composable
fun TutorialWindow(settings: Settings, onClose: () -> Unit) {
    val c = LocalPalette.current
    val shape = RoundedCornerShape(6.dp)
    val all = lessons(settings)
    var at by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val glass = remember(LocalConfiguration.current) { Glass.of(context) }
    fun skip() { at = all.lastIndex }
    ScaledDialog(::skip, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(12.dp).widthIn(max = 520.dp).background(c.panel, shape).border(1.dp, c.line, shape)) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 18.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("How TabCAD works"), Modifier.weight(1f), 17, bold = true)
                if (at < all.lastIndex) DialogButton(tr("Skip"), ::skip)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) { LessonView(all[at], at, settings) }
            Steps(at, all.size, { at = it }) { if (at == all.lastIndex) DialogButton(tr("Confirm"), { settings.measure(glass, settings.pxPerMm(glass)); onClose() }, primary = true) else DialogButton(tr("Next"), { ++at }, primary = true) }
            Label(if (at == all.lastIndex) tr("Press Confirm when the scale matches. You can change it later in Settings, General.") else tr("You find this again in Settings, Tutorial."), Modifier.padding(start = 18.dp, end = 18.dp, bottom = 12.dp), 12, c.dim)
        }
    }
}

/** The same in the settings, where every part can be chosen. The screen is calibrated on the page General. */
@Composable
internal fun TutorialPage(settings: Settings) {
    val c = LocalPalette.current
    val all = lessons(settings).filter { it.picture != null }
    var at by rememberSaveable { mutableIntStateOf(0) }
    Spacer(Modifier.height(10.dp))
    LessonView(all[at], at, settings)
    Steps(at, all.size, { at = it }) { DialogButton(tr("Next"), { ++at }, primary = true, enabled = at < all.lastIndex) }
    all.forEachIndexed { i, lesson ->
        Pressable({ at = i }, Modifier.fillMaxWidth().height(40.dp), lit = i == at, hint = tr("Tutorial {0}", lesson.title)) {
            Label("${i + 1}   ${lesson.title}", Modifier.align(Alignment.CenterStart).padding(start = 12.dp), 14, if (i == at) c.accent else c.text, bold = i == at)
        }
    }
    Label(tr("It describes how your pen, hand and menu are set now."), Modifier.padding(top = 8.dp), 12, c.dim, lines = 2)
}

@Composable
private fun Steps(at: Int, count: Int, go: (Int) -> Unit, next: @Composable () -> Unit) {
    val c = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        DialogButton(tr("Back§step"), { go(at - 1) }, enabled = at > 0)
        Row(Modifier.weight(1f).semantics { contentDescription = tr("Step {0} of {1}", at + 1, count) }, Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            for (i in 0 until count) Spacer(Modifier.size(if (i == at) 10.dp else 7.dp).background(if (i == at) c.accent else c.off, CircleShape))
        }
        next()
    }
}

@Composable
private fun LessonView(lesson: Lesson, at: Int, settings: Settings) {
    val c = LocalPalette.current
    LaunchedEffect(at, lesson.text) { trace("tutorial ${at + 1} ${lesson.title}: ${lesson.text}") }
    val picture = lesson.picture
    if (picture == null) Box(Modifier.padding(top = 10.dp)) { Calibration(settings, saves = false) }
    else key(at) { // each one begins at its start
        val time = rememberInfiniteTransition(label = "tutorial").animateFloat(0f, 1f, infiniteRepeatable(tween(PERIOD, easing = LinearEasing), RepeatMode.Restart), label = "time")
        val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
        Box(Modifier.fillMaxWidth().aspectRatio(WIDTH / HEIGHT).background(c.bar, Rounded).border(1.dp, c.line, Rounded).clipToBounds().drawBehind { // the time is read only here, so that nothing else is done for every frame
            withTransform({ scale(size.width / WIDTH, size.width / WIDTH, Offset.Zero) }) { picture(Stage(this, c, paint), time.value) }
        })
    }
    Label(lesson.title, Modifier.padding(top = 12.dp), 16, bold = true)
    Label(lesson.text, Modifier.padding(top = 4.dp).heightIn(min = 60.dp), 14, lines = 7)
}

private const val PERIOD = 2800 // ms
private const val WIDTH = 320f
private const val HEIGHT = 180f

/** From 0 to 1 while [t] goes from [from] to [to], gently at both ends */
private fun ramp(t: Float, from: Float, to: Float): Float { val x = ((t - from) / (to - from)).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
private fun mix(a: Offset, b: Offset, f: Float) = a + (b - a) * f

private const val FRONT = 2 // the faces of a block: twice the axis, and one more on its far end
private const val SIDE = 1
private const val TOP = 5

/** A block as it is seen from the front and above */
private class Block(val at: Offset, val size: Float, val yaw: Float = -0.6f, val tall: Float = 1f) {
    private val half = floatArrayOf(1.15f, 0.8f)
    private fun view(x: Float, y: Float, z: Float): Offset {
        val far = x * sin(yaw) + y * cos(yaw)
        return at + Offset(x * cos(yaw) - y * sin(yaw), -(z * cos(PITCH) + far * sin(PITCH))) * size
    }
    private fun height(up: Boolean) = if (up) -0.5f + tall else -0.5f
    /** Corners by their bits: 1 = right, 2 = back, 4 = top */
    fun corner(i: Int) = view(if (i and 1 != 0) half[0] else -half[0], if (i and 2 != 0) half[1] else -half[1], height(i and 4 != 0))
    fun face(id: Int): List<Offset> {
        val axis = 1 shl id / 2
        val (b, c) = listOf(1, 2, 4).filter { it != axis }
        val base = if (id % 2 == 1) axis else 0
        return listOf(corner(base), corner(base or b), corner(base or b or c), corner(base or c))
    }
    fun middle(id: Int) = face(id).let { mix(it[0], it[2], 0.5f) }
    fun seen(id: Int): Boolean {
        val out = if (id % 2 == 1) 1f else -1f
        return when (id / 2) { 0 -> -out * sin(yaw); 1 -> -out * cos(yaw); else -> out } > 0.001f
    }
}
private const val PITCH = 0.6f

/** Draws on a sheet of 320 x 180. */
private class Stage(val on: DrawScope, val c: Palette, val paint: Paint) {
    val glass = lerp(c.panel, c.accent, if (c.contrast) 0.15f else 0.12f)
    fun line(a: Offset, b: Offset, color: Color = c.text, width: Float = 1.6f) = on.drawLine(color, a, b, width, StrokeCap.Round)
    fun shape(p: List<Offset>, fill: Color?, edge: Color? = c.text, width: Float = 1.6f) {
        val path = Path().apply { moveTo(p[0].x, p[0].y); for (q in p.drop(1)) lineTo(q.x, q.y); close() }
        if (fill != null) on.drawPath(path, fill)
        if (edge != null) on.drawPath(path, edge, style = Stroke(width, join = StrokeJoin.Round))
    }
    fun words(text: String, at: Offset, color: Color = c.text, size: Float = 10f) {
        paint.color = color.toArgb()
        paint.textSize = size
        on.drawContext.canvas.nativeCanvas.drawText(text, at.x, at.y + size * 0.36f, paint)
    }
    fun plate(at: Offset, w: Float, h: Float, fill: Color, edge: Color) {
        val corner = CornerRadius(4f)
        on.drawRoundRect(fill, at - Offset(w / 2, h / 2), Size(w, h), corner)
        on.drawRoundRect(edge, at - Offset(w / 2, h / 2), Size(w, h), corner, Stroke(1.2f))
    }
    fun icon(name: String, at: Offset, size: Float) = on.drawIcon(name, c.text, c.accent, at - Offset(size / 2, size / 2), size)
    fun block(b: Block, vararg lit: Int) {
        for (id in 0..5) if (b.seen(id)) shape(b.face(id), if (id in lit) lerp(c.panel, c.accent, 0.65f) else glass)
    }
    fun ring(at: Offset, strength: Float) { if (strength > 0) on.drawCircle(c.accent.copy(alpha = strength), 20f - 6 * strength, at, style = Stroke(2.5f)) }

    /** The end of a finger that comes from below; [down] is 1 while it touches */
    fun drawFinger(at: Offset, down: Float, lean: Float = 0.25f) {
        ring(at, down)
        val tip = at + Offset(lean, 1f) * (1 - down) * 9f
        val end = tip + Offset(lean, 1f) * 200f
        line(tip, end, c.text, 21f)
        line(tip, end, lerp(c.raised, c.text, 0.18f), 18f)
    }

    /** The pen, held by the right or the left hand */
    fun drawPen(at: Offset, down: Float, left: Boolean, pressed: Boolean = false) {
        ring(at, down)
        val way = Offset(if (left) -0.6f else 0.6f, -0.8f)
        val across = Offset(-way.y, way.x)
        val tip = at + way * (1 - down) * 9f
        fun spot(along: Float, aside: Float) = tip + way * along + across * aside
        shape(listOf(tip, spot(15f, 5f), spot(260f, 5f), spot(260f, -5f), spot(15f, -5f)), c.raised)
        shape(listOf(tip, spot(6f, 2f), spot(6f, -2f)), c.text)
        line(spot(27f, 0f), spot(43f, 0f), if (pressed) c.accent else c.dim, if (pressed) 6f else 4f)
    }
    fun touch(pen: Boolean, left: Boolean, at: Offset, down: Float) = if (pen) drawPen(at, down, left) else drawFinger(at, down)
}

private fun Stage.turn(t: Float) {
    val f = ramp(t, 0.15f, 0.75f)
    val yaw = -0.95f + 0.7f * f
    block(Block(Offset(150f, 74f), 44f, yaw))
    block(Block(Offset(286f, 32f), 13f, yaw), FRONT)
    drawFinger(Offset(105f + 90 * f, 138f), ramp(t, 0.05f, 0.13f) * (1 - ramp(t, 0.8f, 0.9f)))
}

private fun Stage.zoom(t: Float) {
    val move = ramp(t, 0.1f, 0.4f)
    val spread = ramp(t, 0.52f, 0.85f)
    val middle = mix(Offset(112f, 100f), Offset(168f, 100f), move)
    block(Block(middle + Offset(0f, -22f), 26f + 20 * spread))
    val apart = Offset(24f + 34 * spread, -10f - 14 * spread)
    val down = ramp(t, 0.02f, 0.09f)
    drawFinger(middle + Offset(0f, 32f) - apart, down, -0.15f)
    drawFinger(middle + Offset(0f, 32f) + apart, down, 0.3f)
}

/** 1 in the middle of a tap at the time [at] */
private fun tap(t: Float, at: Float) = ramp(t, at - 0.07f, at) * (1 - ramp(t, at + 0.05f, at + 0.12f))

private fun Stage.select(t: Float, pen: Boolean, left: Boolean) {
    val b = Block(Offset(160f, 84f), 50f)
    val edge = t >= 0.3f && t < 0.68f
    block(b, *(if (t >= 0.68f) intArrayOf(TOP) else intArrayOf()))
    if (edge) line(b.corner(4), b.corner(5), c.accent, 5f)
    val onEdge = mix(b.corner(4), b.corner(5), 0.4f)
    val onFace = b.middle(TOP)
    if (pen) {
        if (t < 0.5f) drawPen(onEdge + Offset(0f, -14f) * (1 - ramp(t, 0f, 0.25f)), tap(t, 0.3f), left)
        else drawFinger(onFace + Offset(30f, 60f) * (1 - ramp(t, 0.5f, 0.64f)), tap(t, 0.68f))
    } else drawFinger(mix(onEdge, onFace, ramp(t, 0.45f, 0.62f)), tap(t, 0.3f) + tap(t, 0.68f))
}

private fun Stage.several(t: Float, pen: Boolean, left: Boolean) {
    val b = Block(Offset(if (pen && left) 135f else 185f, 80f), 48f)
    val lit = listOf(0.35f to FRONT, 0.7f to SIDE).filter { t >= it.first }.map { it.second }
    block(b, *lit.toIntArray())
    drawFinger(Offset(if (pen && left) 275f else 45f, 118f), ramp(t, 0.05f, 0.13f), if (pen && left) 0.25f else -0.25f)
    touch(pen, left, mix(b.middle(FRONT), b.middle(SIDE), ramp(t, 0.45f, 0.62f)), tap(t, 0.35f) + tap(t, 0.7f))
}

private fun Stage.commands(t: Float, button: Boolean, left: Boolean, menu: List<Command>) {
    val middle = Offset(WIDTH / 2, HEIGHT / 2)
    val open = ramp(t, 0.35f, 0.42f)
    if (button) {
        val at = Offset(WIDTH / 2, 150f)
        if (open < 1) { plate(at, 34f, 30f, if (t > 0.27f) c.hover else c.raised, c.line); icon("wheel", at, 22f); words(tr("Commands"), at + Offset(52f, 0f)) }
        if (t < 0.4f) drawFinger(at + Offset(12f, 24f) * (1 - ramp(t, 0f, 0.2f)), tap(t, 0.27f))
    } else if (t < 0.6f) drawPen(middle, 0f, left, pressed = t > 0.25f && t < 0.5f)
    if (open <= 0) return
    on.drawCircle(c.accent, 14f, middle, style = Stroke(2f))
    menu.take(MENU_PLACES.size).forEachIndexed { i, command -> if (command != Command.None) {
        val at = middle + ringPlace(i) * open
        plate(at, 40f, 40f, c.raised, c.line)
        icon(command.glyph, at, 24f)
    } }
}

private fun Stage.sketch(t: Float, pen: Boolean, left: Boolean) {
    for (i in 1..15) line(Offset(i * 20f, 0f), Offset(i * 20f, HEIGHT), c.line.copy(alpha = 0.35f), 0.7f)
    for (i in 1..8) line(Offset(0f, i * 20f), Offset(WIDTH, i * 20f), c.line.copy(alpha = 0.35f), 0.7f)
    val from = Offset(100f, 40f)
    val to = mix(from + Offset(4f, 4f), Offset(220f, 120f), ramp(t, 0.15f, 0.6f))
    if (t > 0.12f) shape(listOf(from, Offset(to.x, from.y), to, Offset(from.x, to.y)), c.accent.copy(alpha = 0.2f), c.accent, 2.4f)
    if (t > 0.72f) {
        for (x in listOf(from.x, to.x)) line(Offset(x, 36f), Offset(x, 18f), c.dim, 1f)
        line(Offset(from.x, 23f), Offset(140f, 23f), c.dim, 1f)
        line(Offset(180f, 23f), Offset(to.x, 23f), c.dim, 1f)
        words("60 mm", Offset(160f, 23f), size = 11f)
    }
    if (t < 0.75f) touch(pen, left, to, ramp(t, 0.05f, 0.13f) * (1 - ramp(t, 0.62f, 0.68f)))
}

private fun Stage.extrude(t: Float, pen: Boolean, left: Boolean) {
    val pull = ramp(t, 0.42f, 0.8f)
    val b = Block(Offset(160f, 92f), 46f, tall = 0.01f + 1.1f * pull)
    block(b, TOP)
    if (t < 0.22f) shape(b.face(TOP), glass) // not selected yet
    val foot = b.middle(TOP)
    val head = foot + Offset(0f, -34f)
    if (t > 0.3f) {
        line(foot, head, c.accent, 4f)
        shape(listOf(head + Offset(0f, -10f), head + Offset(7f, 3f), head + Offset(-7f, 3f)), c.accent, c.accent)
    }
    if (t < 0.9f) touch(pen, left, if (t < 0.3f) foot else mix(foot, head, ramp(t, 0.3f, 0.38f)), tap(t, 0.2f) + ramp(t, 0.36f, 0.42f) * (1 - ramp(t, 0.82f, 0.88f)))
}

private fun Stage.change(t: Float, pen: Boolean, left: Boolean) {
    if (treeStyle) { changeInTree(t, pen, left); return }
    val y = 156f
    block(Block(Offset(160f, 78f), 40f, tall = 0.5f + 0.75f * ramp(t, 0.55f, 0.8f)))
    line(Offset(0f, y - 22), Offset(WIDTH, y - 22), c.line)
    listOf("sketch", "extrude", "fillet").forEachIndexed { i, name ->
        val at = Offset(118f + 42 * i, y)
        plate(at, 36f, 34f, if (i == 1 && t > 0.25f) c.hover else c.panel, if (i == 1 && t > 0.25f) c.accent else c.line)
        icon(name, at, 22f)
    }
    if (t < 0.5f) touch(pen, left, Offset(160f, y) + Offset(20f, -20f) * (1 - ramp(t, 0f, 0.2f)), tap(t, 0.25f))
}

private fun Stage.changeInTree(t: Float, pen: Boolean, left: Boolean) {
    block(Block(Offset(215f, 100f), 44f, tall = 0.5f + 0.75f * ramp(t, 0.55f, 0.8f)))
    plate(Offset(62f, 90f), 108f, 150f, c.panel, c.line)
    listOf("sketch", "extrude", "fillet").forEachIndexed { i, name ->
        val at = Offset(62f, 42f + 34 * i)
        if (i == 1 && t > 0.25f) plate(at, 98f, 28f, c.hover, c.accent)
        icon(name, at - Offset(32f, 0f), 20f)
        words(listOf("Sketch1", "Boss-Ext…1", "Fillet1")[i], at + Offset(12f, 0f))
    }
    if (t < 0.5f) touch(pen, left, Offset(75f, 76f) + Offset(20f, 20f) * (1 - ramp(t, 0f, 0.2f)), tap(t, 0.25f))
}
