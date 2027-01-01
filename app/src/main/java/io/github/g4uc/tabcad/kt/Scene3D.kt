package io.github.g4uc.tabcad.kt

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.IEEErem
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.withSign
import kotlin.math.abs
import kotlin.math.asin

/** The open sketch as the toolbar sees it; the numbers come from sketchState() in jni.cpp. */
class SketchState(private val n: IntArray) {
    val tool get() = n[0]
    val rule get() = n[1]
    val selected get() = n[2]
    val freedoms get() = n[3]
    val areas get() = n[4]
    val canUndo get() = n[5] != 0
    val canRedo get() = n[6] != 0
    val construction get() = n[7] != 0
    val version get() = n[8]
    val items get() = n[9]
    /** Points of the shape that is being drawn */
    val placed get() = n[10]
    val news get() = n[11] != 0
    val selection get() = n[12]
    val pickedAreas get() = n[13]
    /** The line of Mirror, or 0, and whether taps choose it */
    val axis get() = n[15]
    val picksAxis get() = n[16] != 0
    /** The selected lines: 0 there are none, 1 not all are centerlines, 2 all are */
    val centred get() = n[17]
    /** The id of the text that is selected, or 0 */
    val text get() = n[14]
    fun same(other: IntArray) = n.contentEquals(other)
}
/**
 * Section Analysis: a cut across [x], [y], [z], along which the part reaches from [low] to [high]. What is taken away
 * is the part in [front] of the place [at], or the one behind it.
 */
data class Section(val plane: String, val x: Float, val y: Float, val z: Float, val low: Float, val high: Float, val at: Float, val front: Boolean) {
    /** How much is taken away: from the front, or with a minus from the other side; 0 leaves the part whole. */
    val depth get() = if (front) high - at else low - at
    val size get() = high - low
    fun deep(depth: Float) = if (depth >= 0) copy(at = high - depth, front = true) else copy(at = low - depth, front = false)
    fun flipped() = copy(front = !front)
}

/** A constraint of the sketch */
data class Relation(val id: Int, val rule: Int, val picked: Boolean)

/** A dimension waits for its size. */
class Asking(val id: Int, val text: String)

/** State of the 3D view. The logic is in C++ (render/View.cpp), this carries out what it asks for. UI thread only. */
class Scene3D {
    val handle = Native.viewCreate()
    var surface: SceneView? = null

    var yaw by mutableFloatStateOf(-60f); private set
    var pitch by mutableFloatStateOf(30f); private set
    /** Picked items; see the bits in [Native]. */
    var selected by mutableStateOf(emptyList<Int>()); private set
    /** Called when the user picked something else. */
    var onSelect: (List<Int>) -> Unit = {}
    /** A finger rests on the glass: taps add and remove items. */
    var holding by mutableStateOf(false); private set
    /** The same, but Android does not tell any more whether the finger is still there. */
    var assumed = false; private set
    var onHolding: () -> Unit = {}
    /** Something else stands in front of the view: the pen above it means nothing. */
    var covered = false
    var menuAt by mutableStateOf<Offset?>(null) // dp in the view, null = closed
    var penInfo by mutableStateOf("")
    /** Changes with every new picture while [watched], for what is drawn over the part. */
    var frame by mutableIntStateOf(0); private set
    var watched = false
    /** The same for the sizes that stay on the part */
    var pinned = false
    var bodyVisible by mutableStateOf(true); private set
    var gridVisible by mutableStateOf(true); private set
    var originVisible by mutableStateOf(true); private set
    var shows by mutableStateOf(Shows.ShadedEdges); private set
    /** 3D Print colours the walls, so they are always drawn there. */
    var printing = false
        set(value) { if (field != value) { field = value; restyle() } }

    var sketch by mutableStateOf<SketchState?>(null); private set
    /** Changes with everything that is drawn over the view. */
    var drawing by mutableIntStateOf(0); private set
    private var hinted by mutableStateOf("")
    /** What to do next in the open sketch */
    val hint get() = if (projecting) tr("Tap edges of the body") else treeHint(hinted)
    /** Constraints that fit the selected items. */
    var possible by mutableStateOf(emptySet<Int>()); private set
    /** The constraints that hold the selected items */
    var relations by mutableStateOf(emptyList<Relation>()); private set
    /** A constraint has come, or gone when that is false. */
    var onRule: (rule: Int, came: Boolean) -> Unit = { _, _ -> }
    var asking by mutableStateOf<Asking?>(null)
    /** Taps take edges of the body into the sketch. */
    var projecting by mutableStateOf(false); private set
    /** Bodies are out of the way while a sketch is open, unless somebody wants to see them. */
    var bodiesInSketch by mutableStateOf(true); private set
    /** The drawing changed, or the editor has something to say. */
    var onSketch: (changed: Boolean, message: String?) -> Unit = { _, _ -> }

    private var dark = false
    private var endless = true
    private var contrast = false
    private var colors = IntArray(6) { -1 }

    /** The part is as large on the glass as it really is, until somebody zooms. */
    var real by mutableStateOf(false); private set
    private var realHalf = 0f
    private var pxPerMm = 1f

    private val state = FloatArray(8)
    private val handler = Handler(Looper.getMainLooper())
    private val later = Runnable { perform(Native.viewLater(handle, SystemClock.uptimeMillis())) }
    private var turn: ValueAnimator? = null
    private var sized = false
    private var sketchOpen = false

    val selection: String get() = sketch?.let { s ->
        when {
            s.selected > 0 -> if (s.selected == 1) tr("1 item") else tr("{0} items", s.selected)
            s.text != 0 -> tr("Text")
            s.items == 0 -> tr("Empty sketch")
            s.freedoms == 0 -> tr(if (treeStyle) "Fully Defined" else "Fully constrained")
            else -> if (treeStyle) tr("Under Defined") else tr("Under-constrained: {0}", s.freedoms)
        }
    } ?: describe(selected)

    /** The pen draws a box around what it selects */
    var boxing by mutableStateOf(false)
        private set
    fun perform(change: Int) {
        if (change and Native.LATER != 0) { handler.removeCallbacks(later); handler.postDelayed(later, Native.viewLaterDelay(handle).toLong()) }
        if (change and Native.HOLDING != 0) { Native.viewHolding(handle).let { holding = it != 0; assumed = it == 2 }; trace("holding $holding"); onHolding() }
        if (change and Native.PICK != 0) surface?.pick()
        if (change and Native.SELECTION != 0) {
            selected = Native.viewSelection(handle).toList()
            trace("selection ${describe(selected)}")
            onSelect(selected)
        }
        if (change and Native.DRAWING != 0) {
            updateSketch()
            val now = Native.viewBoxing(handle)
            if (now || boxing) ++drawing
            boxing = now
        }
        if (change and (Native.REDRAW or Native.MENU) == 0) return
        Native.viewState(handle, state)
        yaw = state[0]
        if (real && state[2] != realHalf) { real = false; trace("real size off") }
        pitch = state[1]
        if (change and Native.MENU != 0) menuAt = Offset(state[6], state[7])
        if (change and Native.REDRAW != 0) { surface?.requestRender(); if (watched || pinned) ++frame }
        if (debug) surface?.let { v ->
            val at = IntArray(2).also(v::getLocationOnScreen)
            trace("camera ${at[0]} ${at[1]} ${v.width} ${v.height} ${state.take(6).joinToString(" ")}")
        }
    }

    /** The part looks different now, and what is selected may have gone. */
    var onContent: () -> Unit = {}
    /** The selection changes because the app says so and not because of a touch. */
    var quiet = false; private set
    private fun quietly(change: () -> Int) { quiet = true; try { perform(change()) } finally { quiet = false } }
    fun show(scene: Long) { turn?.cancel(); straight = null; quietly { Native.viewShow(handle, scene) }; onContent() }
    fun contentChanged() { quietly { Native.viewContentChanged(handle) }; onContent() }
    fun previewChanged(failed: List<Int>) { quietly { Native.viewPreviewChanged(handle, failed.toIntArray()) }; onContent(); trace("failed ${failed.size}") }
    fun fit() { turn?.cancel(); if (sketch != null) lookAtSketch() else perform(Native.viewFit(handle)) }
    /** What windows hide at every side, from 0 to 1 of the view: [fit] puts the part beside them. */
    fun cover(left: Float, top: Float, right: Float, bottom: Float) = Native.viewCover(handle, left, top, right, bottom)
    fun zoom(factor: Float) = perform(Native.viewZoom(handle, factor))
    fun showReal(pxPerMm: Float, centre: Boolean = true) {
        val v = surface ?: return
        turn?.cancel()
        real = false
        this.pxPerMm = pxPerMm
        perform(Native.viewRealSize(handle, v.resources.scaledDensity() / pxPerMm, centre))
        realHalf = state[2]
        real = true
        trace("real size ${v.height / (2 * realHalf)} px per mm")
    }
    fun fits(pxPerMm: Float): Boolean { val (w, h, roomW, roomH) = room(pxPerMm); return w <= roomW && h <= roomH }
    /** The view or the calibration has changed: the part keeps its real size where there is still room for it. */
    fun keepReal(pxPerMm: Float, centre: Boolean = true) {
        if (!real) return
        if (fits(pxPerMm)) showReal(pxPerMm, centre) else { real = false; trace("real size has no room"); fit() }
    }
    /** What the part takes from here and what the view has room for, in mm: width, height, width, height */
    fun room(pxPerMm: Float): List<Float> {
        val e = towardsEye()
        val y = Math.toRadians(yaw.toDouble())
        val rx = -sin(y).toFloat()
        val ry = cos(y).toFloat()
        val across = reach(rx, ry, 0f)
        val up = reach(-e[2] * ry, e[2] * rx, e[0] * ry - e[1] * rx)
        return listOf(across.endInclusive - across.start, up.endInclusive - up.start, (surface?.width ?: 0) / pxPerMm, (surface?.height ?: 0) / pxPerMm)
    }
    fun orbit(dx: Float, dy: Float) { turn?.cancel(); perform(Native.viewOrbit(handle, dx, dy)) }
    fun clearSelection() = perform(Native.viewClearSelection(handle))
    fun select(ids: List<Int>, others: List<Int> = emptyList()) = quietly { Native.viewSelect(handle, ids.toIntArray(), others.toIntArray()) }
    /** A command that takes areas may take one a second time. With [boxes] the pen selects all that is in the box it draws. */
    fun pickable(kinds: Int, adding: Boolean = false, boxes: Boolean = adding) = Native.viewPickable(handle, if (kinds != Native.ANYTHING && kinds and Native.AREAS != 0) kinds or Native.USED else kinds, adding, boxes)
    /** Then only the pen selects lines, and a finger faces and areas */
    fun setPenMode(on: Boolean) = Native.viewPenMode(handle, on)
    fun setLeftHanded(left: Boolean) = Native.viewHand(handle, left)
    /** Where the view was touched the last time, in dp */
    var touchedAt = Offset.Zero
    var onTouched: () -> Unit = {}
    fun touched(at: Offset) { turn?.cancel(); touchedAt = at; onTouched() }
    /** The view has another size, as when the tablet is turned: what is drawn over it finds its new place. */
    fun resized() {
        if (!sized) { sized = true; fit() }
        keepReal(pxPerMm, false)
        ++drawing
        ++frame
        redraw()
    }

    private var straight: FloatArray? = null // onto the sketch that was opened last in this part
    /** Turns a view that looks straight onto something, where neither a height nor the other planes can be seen. One that is oblique already stays as it is. */
    fun overview() {
        val e = towardsEye()
        val s = straight
        if (e.none { abs(it) > FACING } && (s == null || abs(e[0] * s[0] + e[1] * s[1] + e[2] * s[2]) <= FACING)) return
        turnTo(yaw + 30, if (abs(pitch) > 60) 30f.withSign(pitch) else if (pitch > 30) pitch - 30 else pitch + 30)
        trace("view oblique")
    }
    fun turnTo(toYaw: Float, toPitch: Float) {
        turn?.cancel()
        val fromYaw = yaw
        val fromPitch = pitch
        val delta = (toYaw - fromYaw).IEEErem(360f) // the shorter way round
        turn = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener {
                val t = it.animatedValue as Float
                perform(Native.viewAngles(handle, fromYaw + delta * t, fromPitch + (toPitch - fromPitch) * t))
            }
            start()
        }
    }

    /** Opens the marking menu in the middle, for those who have no pen button. */
    fun openMenu() { surface?.let { val d = it.resources.scaledDensity(); menuAt = Offset(it.width / d / 2, it.height / d / 2) } }

    fun setStyle(dark: Boolean, look: Look) { this.dark = dark; endless = look.endlessGrid; contrast = look.contrast; colors = look.viewColors(dark); restyle() }
    fun toggleGrid() { gridVisible = !gridVisible; restyle() }
    fun toggleOrigin() { originVisible = !originVisible; restyle() }
    fun showAs(style: Shows) { shows = style; restyle(); trace("shows $style") }
    fun toggleBody() { clearSelection(); bodyVisible = !bodyVisible; restyle() }
    private fun restyle() = perform(Native.viewStyle(handle, dark, bodyVisible, gridVisible, endless, contrast, originVisible, (if (printing) Shows.ShadedEdges else shows).ordinal, colors))

    /** The Render mode, or null for the usual view */
    fun setStudio(s: Studio?) {
        perform(Native.viewStudio(handle, s != null, s?.backdrop ?: 0, s?.light ?: 0f, s?.bright ?: 1f, s?.floor ?: true))
        trace("studio ${if (s == null) "off" else "${s.backdrop} ${s.light} ${s.bright} ${s.floor}"}")
    }
    fun redraw() = perform(Native.REDRAW)

    fun setSection(s: Section?) {
        val side = if (s?.front == false) -1 else 1
        perform(if (s == null) Native.viewSection(handle, false, 0f, 0f, 1f, 0f) else Native.viewSection(handle, true, s.x * side, s.y * side, s.z * side, s.at * side))
        trace("section ${if (s == null) "off" else "${s.plane} ${Format.number(s.depth.toDouble())} of ${Format.number(s.size.toDouble())}"}")
    }
    /** From where to where the part reaches in this direction */
    fun reach(x: Float, y: Float, z: Float): ClosedFloatingPointRange<Float> {
        val ends = FloatArray(2)
        Native.viewExtent(handle, x, y, z, ends)
        return ends[0]..maxOf(ends[0], ends[1])
    }
    /** Turns the view when the cut could not be seen from here. */
    fun faceCut(s: Section) {
        val side = if (s.front) 1 else -1
        val n = floatArrayOf(s.x * side, s.y * side, s.z * side)
        val e = towardsEye()
        val towards = n[0] * e[0] + n[1] * e[1] + n[2] * e[2]
        if (towards > 0.08f) return
        for (i in 0..2) e[i] += n[i] * (if (towards > -0.4f) 0.5f - 2 * towards else -2 * towards) // as in a mirror
        val flat = hypot(e[0], e[1])
        turnTo(if (flat < 1e-3f) yaw else Math.toDegrees(atan2(e[1].toDouble(), e[0].toDouble())).toFloat(), Math.toDegrees(atan2(e[2].toDouble(), flat.toDouble())).toFloat())
    }
    /** From the part towards the eye */
    fun towardsEye(): FloatArray {
        val y = Math.toRadians(yaw.toDouble())
        val p = Math.toRadians(pitch.toDouble())
        return floatArrayOf((cos(p) * cos(y)).toFloat(), (cos(p) * sin(y)).toFloat(), sin(p).toFloat())
    }

    /** Straight onto a face that looks along [n] */
    fun lookOnto(n: FloatArray) {
        val upright = abs(n[2]) > 0.999f
        turnTo(if (upright) Math.round(yaw / 90) * 90f else Math.toDegrees(atan2(n[1], n[0]).toDouble()).toFloat(), Math.toDegrees(asin(n[2].coerceIn(-1f, 1f)).toDouble()).toFloat())
        trace("view onto ${n[0]} ${n[1]} ${n[2]}")
    }

    // ---- sketch ------------------------------------------------------------------

    fun openSketch(sketch: Long, fingerDraws: Boolean) {
        turn?.cancel()
        menuAt = null
        this.sketch = null
        sketchOpen = true
        rubber = 0.0
        perform(Native.viewOpenSketch(handle, sketch, fingerDraws))
        Native.sketchDo(handle, Native.SKETCH_BODIES, if (bodiesInSketch) 1.0 else 0.0)
        straight = towardsEye()
    }
    fun closeSketch() {
        project(false)
        sketchOpen = false
        sketch = null
        asking = null
        hinted = ""
        possible = emptySet()
        perform(Native.viewCloseSketch(handle))
        ++drawing
    }
    fun showBodies(on: Boolean) {
        bodiesInSketch = on
        sketchDo(Native.SKETCH_BODIES, if (on) 1.0 else 0.0)
        redraw()
        trace("bodies in the sketch $on")
    }
    fun lookAtSketch() { turn?.cancel(); perform(Native.viewLookAtSketch(handle)) }
    fun drawingText() = Native.sketchText(handle)
    fun replaceDrawing(text: String) { Native.sketchReplace(handle, text); updateSketch() }
    fun useTool(tool: Int) { project(false); Native.sketchTool(handle, tool, 0); updateSketch() }
    fun constrain(rule: Int): String? { project(false); return Native.sketchConstrain(handle, rule).also { updateSketch() } }
    /** The width of the eraser that was chosen, 0 = the tip draws */
    var rubber = 0.0; private set
    fun sketchDo(what: Int, value: Double = 0.0) { if (what == Native.SKETCH_ERASER) rubber = value; Native.sketchDo(handle, what, value); updateSketch() }
    /** Sizes that the next shapes get; an empty one is left to the pen. */
    fun setSizes(first: String, second: String): String? = Native.sketchSizes(handle, first, second).also { updateSketch() }
    fun words(): Words? = Native.sketchWords(handle)?.split('\n', limit = 6)?.let { Words(it[5], it[0], it[1].toInt(), it[2] == "1", it[3], it[4]) }
    /** Changes the selected text, or the one that is drawn next. */
    fun setWords(w: Words): String? {
        if (w.text.isBlank()) return null
        val outline = Letters.outline(w.text, w.font, w.style)
        // Without its font a text keeps its letters, and only its size and place can change.
        if (outline == null && words()?.let { it.text == w.text && it.font == w.font && it.style == w.style } != true) return tr("The font {0} is not on this device. Choose another one, or add it.", Letters.name(w.font))
        val error = Native.sketchSetWords(handle, w.text, w.font, w.style, w.centred, w.height, w.angle, outline ?: FloatArray(0))
        updateSketch()
        trace("text ${w.text.length} ${w.font} ${w.style} ${w.height} ${w.angle}: ${error ?: "fine"}")
        return error
    }
    fun setDimension(text: String): String? {
        val id = asking?.id ?: return null
        val error = Native.sketchSetDimension(handle, id, text)
        if (error == null) asking = null
        updateSketch()
        return error
    }
    var projectsBodies by mutableStateOf(false) // a tap in Project takes the whole body
    fun project(on: Boolean) {
        if (projecting == on) return
        projecting = on
        projectsBodies = false
        if (on) { Native.sketchTool(handle, 0, 0); updateSketch() }
        hinted = Native.sketchHint(handle)
        Native.viewPicking(handle, on)
        redraw() // the bodies come and go
        pickable(if (on) Native.EDGES or Native.FACES else Native.ANYTHING, boxes = true)
        select(emptyList())
    }
    private fun updateSketch() {
        if (!sketchOpen) return
        ++drawing
        hinted = Native.sketchHint(handle)
        val now = Native.sketchState(handle)
        val before = sketch
        if (before?.same(now) == true) return
        val s = SketchState(now)
        sketch = s
        if (before == null || s.version != before.version || s.selection != before.selection) {
            possible = Native.sketchPossible(handle).toSet()
            relations = Native.sketchRelations(handle).toList().chunked(3) { Relation(it[0], it[1], it[2] != 0) }
        }
        val done = Native.sketchDone(handle)
        if (done != 0) onRule(abs(done) - 1, done > 0)
        val message = if (s.news) Native.sketchMessage(handle) else null
        if (s.news) {
            val text = arrayOfNulls<String>(1)
            val id = Native.sketchDimension(handle, text)
            if (id != 0) asking = Asking(id, text[0].orEmpty())
        }
        onSketch(before != null && s.version != before.version, message)
        trace("sketch tool ${s.tool} items ${s.items} areas ${s.areas} freedoms ${s.freedoms} selected ${s.selected} picked ${s.pickedAreas} text ${s.text}")
    }

    companion object {
        private const val ABOVE = Native.EDGE_BIT or Native.AREA_BIT or Native.CURVE_BIT or Native.POINT_BIT or Native.PLANE_BIT
        fun describe(ids: List<Int>): String {
            if (ids.isEmpty()) return tr("Nothing selected")
            val kinds = listOf(
                "edge" to ids.count { it and Native.EDGE_BIT != 0 },
                "area" to ids.count { it and Native.AREA_BIT != 0 },
                "curve" to ids.count { it and Native.CURVE_BIT != 0 },
                "point" to ids.count { it and Native.POINT_BIT != 0 },
                "plane" to ids.count { it and ABOVE == Native.PLANE_BIT },
                "face" to ids.count { it and ABOVE == 0 })
            if (ids.size == 1) return tr(kinds.first { it.second == 1 }.first.replaceFirstChar(Char::uppercase) + " {0}", ids[0] and 0x7FFFF)
            return kinds.filter { it.second > 0 }.joinToString(", ") { (name, n) -> if (n == 1) tr("1 $name") else tr("{0} ${name}s", n) }
        }
    }
}

private const val FACING = 0.966f // within 15 degrees

/** How bodies are shown; the places are those of Shows in render/SceneRenderer.h. */
enum class Shows(private val usual: String, val glyph: String) {
    ShadedEdges("Shaded with Edges", "showsedges"), Shaded("Shaded", "showsshaded"), Hidden("Hidden Lines Removed", "showshidden"), HiddenSeen("Hidden Lines Visible", "showsseen"), Wire("Wireframe", "showswire");
    val title get() = tr(usual)
}
