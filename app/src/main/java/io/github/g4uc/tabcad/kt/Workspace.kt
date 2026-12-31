package io.github.g4uc.tabcad.kt

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.os.Build
import android.os.Process
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/** One step of the timeline. [id] stays the same when it is moved. [user] is the first step that is made of this sketch, or -1. [named]: somebody gave it the name [label]. */
class StepInfo(val kind: String, val suppressed: Boolean, val visible: Boolean, val cuts: Boolean, val user: Int, val named: Boolean, val id: Int, private val wrong: String, private val made: String) {
    val error get() = core(wrong)
    val label get() = if (named) made else core(made)
    val isSketch get() = kind == Kind.Sketch.id
    val isConstruction get() = Kind.of(kind)?.constructs == true
    val isJoint get() = kind == Kind.Joint.id || kind == Kind.AsBuilt.id
}
/** A line of the browser. [step] is where a sketch, plane or axis is in the timeline. [named]: somebody gave it the name [made]. */
class BrowserItem(val kind: String, val id: String, val depth: Int, val visible: Boolean, val step: Int, val paint: String, val named: Boolean, val made: String) { val name get() = if (named) made else core(made) }
/** What Measure found: labels with their values, titles without one, and lines for the view. */
class Measured(answer: Array<String>) {
    val rows = answer.filter { it[0] !in "@=#" }.map { it.split('\t', limit = 2).let { r -> r[0] to r[1] } }
    /** Between two items; the first one is the distance */
    val lines = drawn(answer, '@')
    /** The way between them in steps along X, Y and Z */
    val ways = drawn(answer, '=')
    /** Of an item itself */
    val sizes = drawn(answer, '#')
    /** [at]: both ends. After them, when it is an angle to draw: the way of one arm, the way across it, how far it turns and how long the arms are. */
    class Line(val at: DoubleArray, private val said: String) {
        val turns get() = at.size > 13
        val value get() = said.indexOf(' ').takeIf { said[0] in "RØXYZ" }?.let { said.take(it + 1) + core(said.drop(it + 1)) } ?: core(said)
    }
    private fun drawn(answer: Array<String>, mark: Char) = answer.filter { it[0] == mark }.map { it.split('\t', limit = 3).let { r -> Line(r[1].split(' ').map(String::toDouble).toDoubleArray(), r[2]) } }
}
/** One motion of a joint. */
class JointMove(val key: String, private val usual: String, val value: Double, val low: Double, val high: Double) { val name get() = core(usual); val angle get() = key.startsWith("turn") }
/** A joint that moves; [leader] is the step of the joint that its first motion follows, or -1. */
class JointInfo(row: String) {
    private val words = row.split('\t')
    val step = words[0].toInt()
    val label get() = core(words[1])
    val leader = words[2].toInt()
    /** How far the leader and this one go while they are linked */
    val link = words.takeLast(2)
    val moves = words.drop(3).dropLast(2).chunked(5).map { JointMove(it[0], it[1], it[2].toDouble(), it[3].toDouble(), it[4].toDouble()) }
    val free get() = if (leader >= 0) moves.drop(1) else moves
}
/** An open window of the Assemble tab: [tool] is DriveJoints, MotionLink, Interference, PartsList or ExplodedView. */
class Bench(val tool: Command) {
    var ready by mutableStateOf(false)
    var joints by mutableStateOf(emptyList<JointInfo>())
    /** Steps of the chosen joints */
    var first by mutableIntStateOf(-1)
    var second by mutableIntStateOf(-1)
    val joint get() = joints.firstOrNull { it.step == first }
    /** What was entered for the motions, by key */
    val values = mutableStateMapOf<String, String>()
    var error by mutableStateOf<String?>(null)
    var contact by mutableStateOf(false)
    var a by mutableStateOf("1")
    var b by mutableStateOf("1")
    /** Shows how far two joints go that are linked already. */
    fun readLink() {
        val one = joint ?: return
        val two = joints.firstOrNull { it.step == second } ?: return
        if (two.leader == one.step) { a = two.link[0]; b = two.link[1] } else if (one.leader == two.step) { a = one.link[1]; b = one.link[0] }
    }
    var rows by mutableStateOf(emptyList<List<String>>())
    /** Of [Native.mass] */
    var mass by mutableStateOf(DoubleArray(0))
    var of by mutableStateOf(false) // only of what was selected
    var apart by mutableFloatStateOf(0f)
}
/** At a tapped face: the [step] that made it, the first [sketch] of that or -1, and where the face looks to when it is flat; [at] is in dp. */
class FaceMenu(val part: Part, val id: Int, val at: Offset, val step: Int, val sketch: Int, val normal: FloatArray?)
/** A size of the part, with its own parameters and suppressed steps */
class ConfigInfo(val nr: Int, val name: String, val used: Boolean)
/** Steps beside each other that the tree shows below one name */
class StepFolder(val id: String, val first: Int, val last: Int, val name: String)
class ParameterInfo(val name: String, val text: String, val value: String) { val wrong get() = value.startsWith("!") }

/** One open part as the UI sees it. The model itself is in C++. */
class Part(val handle: Long, name: String, val id: String = UUID.randomUUID().toString()) {
    var name by mutableStateOf(name)
    var uri by mutableStateOf<Uri?>(null)
    var dirty by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var isMesh by mutableStateOf(false)
    var hasBody by mutableStateOf(true)
    var steps by mutableStateOf(emptyList<StepInfo>())
    var browser by mutableStateOf(emptyList<BrowserItem>())
    var step by mutableIntStateOf(0)
    var areas by mutableIntStateOf(0) // of sketches, visible at the moment
    var undo by mutableStateOf(false)
    var redo by mutableStateOf(false)
    var hasDrawing by mutableStateOf(false)
    var section by mutableStateOf<Section?>(null)
    /** Its drawing, when that is what the tab shows */
    var sheet: Sheet? = null
    /** The same for its Render mode */
    var studio: Studio? = null
    /** And for 3D Print */
    var print: PrintStudio? = null
    /** The picture that was opened last, also when its tab is closed */
    var picture: Picture? = null
    var parameters by mutableStateOf(emptyList<ParameterInfo>())
    var configs by mutableStateOf(emptyList<ConfigInfo>())
    var folders by mutableStateOf(emptyList<StepFolder>())
    var message by mutableStateOf("")
        private set
    var changes = 0
    var backedUp = -1
    var autosave: Job? = null
    var closed = false // kernel thread only
    val canUndo get() = !busy && undo
    val canRedo get() = !busy && redo
    val canEdit get() = !busy && !isMesh
    /** [text] is in the language of the interface */
    fun say(text: String) { message = text; trace("message $text") }
    /** What the core says, in English */
    fun tell(text: String) = say(core(text))
    /** What a list of the core calls [made], as the browser shows it */
    fun nameOf(made: String) = browser.firstOrNull { it.made == made }?.name ?: made
}

/** As many items as Document::kSized have their sizes on the part. */
private const val MOST_SIZES = 40

/** What [Workspace.note] shows; a new one each time, also with the same text */
class Notice(val text: String, val good: Boolean)

/** The freehand pen of the sketch, which stays as it was set in the next sketch too */
class FreePen {
    var width by mutableStateOf("2")
    var rubber by mutableStateOf("5")
    var erases by mutableStateOf(false)
    var joins by mutableStateOf(true)
}
/** The window for files: opens one, puts one into the part in view ([inserts], in place of the one of a [step]), or saves [part] with this [output] (null = the part itself). */
class FileWindow(val part: Part?, val output: Output? = null, val quality: Int = 1, val thenClose: Boolean = false, val name: String = part?.name.orEmpty(), val inserts: Boolean = false, val step: Int = -1) {
    val saves get() = part != null
    val extension get() = output?.extension ?: PART_EXTENSION
    /** Null = Documents/TabCAD */
    var place by mutableStateOf<Place?>(null)
}
const val PART_EXTENSION = ".tabcad"
/** What can be opened */
val READABLE = listOf(PART_EXTENSION, ".stl", ".obj", ".3mf", ".brep")

/** How the open command would end; with an [error] it cannot be done like this. */
class Preview(private val wrong: String? = null, val searching: Boolean = false, val largest: Double? = null) { val error get() = wrong?.let(::core); val failed get() = wrong != null }

/** The part whose sketch is open. [step] is the edited one, or -1; [version] is the drawing it began with. */
/** [on]: the plane and the offset that a new sketch was begun with */
class SketchSession(val part: Part, val step: Int, val on: Form? = null) { var version = -1; var finishing = false }

class Recent(val uri: Uri, val name: String)

/** Files that other programs read. [kind] is that of Native.write(), except for PDF, which Android writes. */
enum class Output(val title: String, val extension: String, val kind: Int, val type: String) {
    ThreeMf("3MF", ".3mf", Native.THREE_MF, "model/3mf"), Stl("STL", ".stl", Native.STL, "model/stl"), Obj("OBJ", ".obj", Native.OBJ, "model/obj"), Page("HTML", ".html", Native.PAGE, "text/html"),
    Pdf("PDF", ".pdf", -1, "application/pdf"), Dxf("DXF", ".dxf", Native.DXF, "image/vnd.dxf"), Csv("CSV", ".csv", Native.CSV, "text/csv");
    companion object { const val PDF = -1; val MODEL = listOf(ThreeMf, Stl, Obj, Page) }
}
/** What a 3D printer will get; [open] edges have a hole beside them. */
class PrintCheck(val triangles: Int, val open: Int, val volume: Double, val size: List<Double>)
const val SHARE_DIR = "share"
private val WHOLE_BODIES = setOf("body", "target", "tool", "edge") // fields that take all of a body
private const val SELECTING_MS = 1500L // after the last tap, when nobody tells whether the finger is still there

/**
 * The open parts, files and automatic backup. Call it from the UI thread; the slow
 * work happens on one background thread, because the geometry kernel wants it so.
 */
/** Their windows open with an oblique view. */
private val FROM_SKETCHES = setOf(Kind.Sketch, Kind.Extrude, Kind.Revolve, Kind.Sweep, Kind.Loft)

/** What the large button at the left chooses between */
enum class Mode { Design, Assemble, Picture, Drawing, Render, Print }

class Workspace(private val context: Context, private val settings: Settings) {
    val scene = Scene3D()
    val parts = mutableStateListOf<Part>()
    var current by mutableStateOf<Part?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
    /** Shows for a moment over the part that something was done, or why not */
    var notice by mutableStateOf<Notice?>(null)
    fun note(text: String, good: Boolean) { notice = Notice(text, good); trace("note $text") }
    /** The command whose window is open. */
    var form by mutableStateOf<Form?>(null)
        private set
    var sketch by mutableStateOf<SketchSession?>(null)
        private set
    var parametersOpen by mutableStateOf(false)
    /** The 2D drawing that is shown in place of the 3D view. */
    var sheet by mutableStateOf<Sheet?>(null)
        private set
    /** The 3D Print mode is on. */
    var print by mutableStateOf<PrintStudio?>(null); private set
    /** A mode that only looks at the part */
    val looking get() = studio != null || print != null
    /** The Render mode is on. */
    var studio by mutableStateOf<Studio?>(null)
        private set
    /** The Picture tab, in place of the 3D view */
    var picture by mutableStateOf<Picture?>(null)
        private set
    var exportOpen by mutableStateOf(false)
    var files by mutableStateOf<FileWindow?>(null)
    var preview by mutableStateOf(Preview())
        private set
    /** Where the arrow of the open command starts, and its direction */
    var pull by mutableStateOf<DoubleArray?>(null)
    /** An arrow is held. A part that takes long to make then shows only the pulled shape; letting go makes the whole. */
    var pulling = false
        set(on) { if (field == on) return; field = on; if (!on && form != null) showPreview() }
    private var longest = 0L // of the exact previews of the open command, in ms
    /** The window of Section Analysis is open; the section itself belongs to the part. */
    var sectioning by mutableStateOf(false); private set
    /** The window of Measure is open. */
    var measuring by mutableStateOf(false); private set
    /** The toolbar is the one for putting parts together. */
    var assembling by mutableStateOf(false)
    /** What the large button at the left says; a sketch belongs to Design or Assemble. */
    val mode get() = if (sheet != null) Mode.Drawing else if (picture != null) Mode.Picture else if (studio != null) Mode.Render else if (print != null) Mode.Print else if (assembling) Mode.Assemble else Mode.Design
    fun allows(mode: Mode): Boolean {
        val part = current ?: return false
        return when (mode) { Mode.Design, Mode.Assemble -> true; Mode.Picture -> part.canEdit; Mode.Drawing -> part.canEdit && part.hasBody; Mode.Render, Mode.Print -> !part.busy && part.hasBody }
    }
    /** From any mode straight to another one. An open sketch is finished first, and stays open when that is not possible. */
    fun go(to: Mode) {
        if (to == mode || !allows(to)) return
        scope.launch {
            val part = current
            if (!leaveSketch() || current !== part || to == mode || !allows(to)) return@launch
            closeDrawing()
            closePicture()
            closeRender()
            closePrint()
            trace("mode $to")
            when (to) {
                Mode.Design, Mode.Assemble -> assembling = to == Mode.Assemble
                Mode.Picture -> openPicture()
                Mode.Drawing -> openDrawing()
                Mode.Render -> openRender()
                Mode.Print -> openPrint()
            }
        }
    }
    /** The window for the files of the model opens over every mode; a sketch is finished first, because the files hold only bodies that are ready. */
    fun openExport() {
        scope.launch {
            val part = current
            if (!leaveSketch() || part == null) return@launch
            val p = print
            val turn = p?.let { onPrint(it) { h -> Native.printTurn(h, it.chosen) } } ?: DoubleArray(0) // it lies in the file as it does there
            onKernel(part, Unit) { Native.layForPrint(it, turn) }
            if (part === current) exportOpen = true
        }
    }
    var bench by mutableStateOf<Bench?>(null); private set
    private var benchJob: Job? = null
    private var benchWanted = false
    var measured by mutableStateOf<Measured?>(null); private set
    private var focusWanted by mutableStateOf(false)
    /** Only the view and its bar are there. Drawing and Picture have no such bar, so they always show everything. */
    val focused get() = focusWanted && sheet == null && picture == null
    fun focus(on: Boolean) { if (on != focusWanted) { focusWanted = on; trace("focus $on") } }
    /** Nothing that touches the screen does anything, but for the lock itself. A new start is never locked. */
    var locked by mutableStateOf(false); private set
    fun lock(on: Boolean) { if (on != locked) { locked = on; refused = 0; trace("lock $on") } }
    /** Where the lock is in the window, in pixels: null while it is not on the screen, and then nothing is locked. */
    var lockAt: android.graphics.RectF? = null
    /** How often the lock kept a touch away */
    var refused by mutableStateOf(0)
    private var measureJob: Job? = null
    /** The sizes of the selected items stay on the part, whatever else is done, until this is switched off. */
    var sizing by mutableStateOf(false); private set
    var sizes by mutableStateOf<Measured?>(null); private set
    /** Other windows have their own use for taps and for the place on the part. */
    val sizesSeen get() = sizing && !measuring && sketch == null && sheet == null && picture == null && studio == null && print == null
    private var sizeJob: Job? = null
        private set
    /** Set while the start waits for an answer: open the last parts again (true) or start without them? */
    var reopen by mutableStateOf<CompletableDeferred<Boolean>?>(null)
        private set
    val recent = mutableStateListOf<Recent>()

    private val scope = MainScope()
    private val kernel = Executors.newSingleThreadExecutor { Thread(null, { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4 * Process.THREAD_PRIORITY_LESS_FAVORABLE); it.run() }, "kernel", 16L shl 20) }.asCoroutineDispatcher()
    private val sessionDir = File(context.filesDir, "session")
    private val asideDir = File(context.filesDir, "session-damaged")
    private val sessionFile = File(context.filesDir, "session.json")
    private val recentFile = File(context.filesDir, "recent.json")
    private val startMark = File(context.filesDir, "starting")
    private val backupLock = Mutex()
    private var backupJob: Job? = null
    val freePen = FreePen()
    /** The type of each shape in the sketch that was used last */
    val ways = mutableStateMapOf<Int, Int>()
    /** Of Offset: a copy on one side, on both with a distance for each, or on both with the same one */
    var copies by mutableStateOf(0)
    /** The next text of a sketch */
    var words by mutableStateOf(Words())
    /** The font that was just added, for the text whose window is open */
    var newFont by mutableStateOf<String?>(null)
    private var previewJob: Job? = null
    private var limitJob: Job? = null
    private var waitJob: Job? = null
    private var wanted = false // the newest values are not in a preview yet
    private var onlySelection = false
    /** Entries of the browser whose items are selected in the view */
    var browsed by mutableStateOf(emptySet<String>()); private set
    private var browsing = false
    /** Steps that made what is selected in the view, for the tree */
    var makers by mutableStateOf(emptySet<Int>()); private set
    /** What can be done with the face that was tapped, in the layout with the tree */
    var faceMenu by mutableStateOf<FaceMenu?>(null)
    private var shown: Part? = null
    private val restored = scope.launch { restore() }

    init {
        scene.onSelect = ::picked
        scene.onTouched = { faceMenu = null }
        scene.onSketch = ::sketched
        scene.onContent = ::renewSizes
        scene.onRule = { rule, came ->
            val name = Command.entries.firstOrNull { it.rule == if (rule == Native.POINT_ON) Command.Coincident.rule else rule }?.title.orEmpty()
            val text = if (came) tr("{0} added", name) else tr("{0} deleted", name)
            current?.say(text)
            note(text, true)
        }
        scene.onHolding = { if (form != null) showPreview() }
    }

    private fun launch(block: suspend () -> Unit) = scope.launch { restored.join(); block() }

    /** Runs [block] on the kernel thread, unless the part was closed before its turn came. */
    private suspend fun <T> onKernel(part: Part, closed: T, block: (Long) -> T): T =
        withContext(kernel) { if (part.closed) closed else block(part.handle) }

    // ---- parts -----------------------------------------------------------------

    private fun unusedName(base: String): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { n -> parts.none { it.name == n } }

    private suspend fun add(handle: Long, name: String, id: String? = null): Part {
        val part = if (id == null) Part(handle, name) else Part(handle, name, id)
        refresh(part, withContext(kernel) { Snapshot(handle) })
        parts += part
        return part
    }

    private class Snapshot(handle: Long) {
        val steps = Native.steps(handle).map { line -> line.split('\t', limit = 9).let { StepInfo(it[0], it[1] == "1", it[2] == "1", it[3] == "1", it[4].toInt(), it[5] == "1", it[6].toInt(), it[7], it[8]) } }
        val state: IntArray = Native.state(handle)
        val browser = Native.browser(handle).map { line -> line.split('\t', limit = 8).let { BrowserItem(it[0], it[1], it[2].toInt(), it[3] == "1", it[4].toInt(), it[5], it[6] == "1", it[7]) } }
        val configs = Native.configurations(handle).map { it.split('\t').let { c -> ConfigInfo(c[0].toInt(), c[1], c[2] == "1") } }
        val folders = Native.stepFolders(handle).map { it.split('\t', limit = 4).let { f -> StepFolder(f[0], f[1].toInt(), f[2].toInt(), f[3]) } }
        val parameters = Native.parameters(handle).toList().chunked(3) { ParameterInfo(it[0], it[1], it[2]) }
    }
    private fun refresh(part: Part, s: Snapshot) {
        part.steps = s.steps
        part.browser = s.browser
        part.step = s.state[0]
        part.isMesh = s.state[1] != 0
        part.hasBody = s.state[2] != 0
        part.undo = s.state[3] != 0
        part.redo = s.state[4] != 0
        part.areas = s.state[5]
        part.hasDrawing = s.state[6] != 0
        part.parameters = s.parameters
        part.configs = s.configs
        part.folders = s.folders
        if (part === current) faceMenu = null // its step can have another number now
        trace("step ${part.step} of ${s.steps.size - 1}: ${s.steps.drop(1).joinToString { it.label + if (it.error.isEmpty()) "" else " (${it.error})" }}")
    }

    fun select(part: Part) {
        if (part === current) return
        if (sketch != null) { scope.launch { if (leaveSketch()) select(part) }; return }
        closeForm()
        closeMeasure()
        parametersOpen = false
        exportOpen = false
        current?.sheet = sheet
        sheet = part.sheet
        studio = part.studio
        print = part.print
        picture = part.picture?.takeIf { it.open }
        resetPicking()
        scene.covered = sheet != null || picture != null
        browsed = emptySet()
        current = part
        trace("tabs ${parts.size} current ${part.name}")
        scope.launch {
            val (error, now) = onKernel(part, null) { Native.setActive(it, true) to Snapshot(it) } ?: return@launch
            if (part !in parts) return@launch
            if (current !== part) { rest(part); return@launch } // another tab was tapped meanwhile
            error?.let(part::tell)
            val p = part.print
            val made = p?.let { onPrint(it, Native::printScene) }
            if (current !== part) { rest(part); return@launch }
            val printed = made?.takeIf { part.print === p } // it may have been closed meanwhile
            scene.show(printed ?: Native.scene(part.handle))
            if (printed != null) p?.seen = true
            scene.setSection(if (part.print == null) part.section else null)
            scene.setStudio(part.studio)
            refresh(part, now)
            val old = shown
            shown = part
            if (old != null && old !== part && old in parts) rest(old)
            if (sheet?.part === part) draw(null)
        }
        scheduleBackup()
    }
    private suspend fun rest(part: Part) { onKernel(part, null) { if (part === current) null else Native.setActive(it, false) } }

    fun newFile() = create("Untitled", tr("New file"), Native::newFile)
    private fun create(name: String, message: String, make: () -> Long) = launch { createNow(name, message, make) }
    private suspend fun createNow(name: String, message: String, make: () -> Long) {
        val handle = withContext(kernel) { make() }
        if (handle == 0L) { problem = tr("The part could not be created."); return }
        add(handle, unusedName(name)).also { it.say(message); select(it) }
    }

    fun close(part: Part) {
        val index = parts.indexOf(part)
        if (index < 0) return
        if (sketch?.part === part) { sketch = null; scene.closeSketch() }
        if (current === part) { closeMeasure(); form = null; stopPreview(); resetPicking() }
        if (sheet?.part === part) closeDrawing()
        if (picture?.part === part) closePicture()
        if (studio?.part === part) closeRender()
        part.print?.let(::freePrint)
        if (print?.part === part) print = null
        parts.removeAt(index)
        scope.launch(kernel) { part.closed = true; Native.free(part.handle); File(sessionDir, part.id).delete() }
        if (shown === part) shown = null
        part.autosave?.cancel()
        if (parts.isEmpty()) newFile()
        else if (current === part) select(parts[index.coerceAtMost(parts.size - 1)])
        scheduleBackup()
    }

    // ---- modelling ---------------------------------------------------------------

    /** Changes the part. [done] is the message, or null for the name of the current step. */
    private fun change(part: Part, done: String?, action: (Long) -> String?) {
        if (!part.canEdit || sketch != null || print != null) return // 3D Print calculates with the part as it was
        part.busy = true
        launch {
            val result = onKernel(part, null) { action(it) to Snapshot(it) }
            part.busy = false
            val (error, after) = result ?: return@launch
            if (error != null) { part.tell(error); return@launch }
            changed(part, after, done)
            closeForm(false)
        }
    }
    private fun changed(part: Part, after: Snapshot, done: String?) {
        val wrong = after.steps.count { it.error.isNotEmpty() }
        val more = wrong > part.steps.count { it.error.isNotEmpty() }
        if (part === current) closeBench() // what it shows is not true any more
        refresh(part, after)
        touch(part)
        part.say(if (more) if (wrong == 1) tr("1 step in the timeline cannot be done any more") else tr("{0} steps in the timeline cannot be done any more", wrong) else done ?: part.steps[part.step].label)
        if (shown === part) scene.contentChanged()
        if (studio?.part === part && !part.hasBody) closeRender()
        sheet?.let { if (it.part === part) draw(null) }
    }
    private fun touch(part: Part) {
        part.dirty = true
        part.changes++
        scheduleBackup()
        scheduleAutosave(part)
    }

    private fun history(what: Int, step: Int, message: String?) {
        val part = current ?: return
        if (form != null) { closeForm(); if (what == Native.UNDO || what == Native.REDO) return } // the first undo is for the open command
        change(part, message) { Native.history(it, what, step) }
    }
    fun undo() { picture?.let { it.undo(); trace(it); return }; if (sketch != null) scene.sketchDo(Native.SKETCH_UNDO) else history(Native.UNDO, 0, tr("Undone")) }
    fun redo() { picture?.let { it.redo(); trace(it); return }; if (sketch != null) scene.sketchDo(Native.SKETCH_REDO) else history(Native.REDO, 0, tr("Redone")) }
    fun goTo(step: Int) {
        val part = current ?: return
        if (step == part.step || step !in part.steps.indices) return
        history(Native.GO_TO, step, part.steps[step].let { if (it.kind == "new") tr("Showing the empty part") else tr("Showing {0}", it.label) })
    }
    fun delete(step: Int) = history(Native.DELETE, step, tr("Step deleted"))
    fun suppress(step: Int, on: Boolean) = history(if (on) Native.SUPPRESS else Native.BRING_BACK, step, if (on) tr("Step suppressed") else tr("Step is back"))
    /** An SVG becomes a sketch, whose curves can be changed one by one. */
    fun loosen(step: Int) = history(Native.LOOSEN, step, tr("The SVG is a sketch now"))
    fun showSketch(step: Int, on: Boolean) = history(if (on) Native.SHOW else Native.HIDE, step, tr(if (on) "{0} shown" else "{0} hidden", current?.steps?.getOrNull(step)?.label ?: tr("Sketch")))

    /** [before] is the step that comes after it then, or the number of steps. */
    fun reorder(step: Int, before: Int, name: String) {
        val part = current ?: return
        if (form != null) closeForm()
        change(part, tr("{0} moved", name)) { Native.reorder(it, step, before) }
        trace("reorder $step $before")
    }
    /** Between which places a step can be moved, as [reorder] counts them */
    suspend fun roomOf(step: Int): IntRange? = current?.let { part -> onKernel(part, null) { Native.room(it, step).let { r -> r[0]..r[1] } } }
    /** Selects the faces that a step of the tree has made. */
    fun lightUp(step: Int) {
        val part = current ?: return
        if (form != null || sketch != null || sheet != null || picture != null || looking || bench != null || measuring || sectioning || part.isMesh) return
        val id = part.steps.getOrNull(step)?.id ?: return
        launch {
            val ids = onKernel(part, null) { Native.idsOf(it, "s$id").toList() } ?: return@launch
            if (part === current && form == null && sketch == null && ids.isNotEmpty()) { scene.select(ids); trace("lit step $step items ${ids.size}") }
        }
    }
    private fun findMakers(ids: List<Int>) {
        val part = current
        faceMenu = null
        if (!treeStyle || part == null || ids.isEmpty() || part.isMesh || sketch != null) { makers = emptySet(); return }
        val face = ids.singleOrNull()?.takeIf { !scene.quiet && !scene.holding && kindOf(it) == Native.FACES && form == null && bench == null && !measuring && !sectioning && !looking && print == null }
        val at = scene.touchedAt
        val revision = Native.viewRevision(scene.handle)
        launch {
            val (found, normal) = onKernel(part, null) { Native.stepsOf(it, ids.toIntArray()).toSet() to face?.let { f -> Native.facePlane(it, f, revision) } } ?: return@launch
            if (part !== current || scene.selected != ids) return@launch
            val step = found.filter { part.steps.getOrNull(it)?.isSketch == false }.maxOrNull()
            if (face != null && step != null && form == null && part.canEdit) {
                faceMenu = FaceMenu(part, face, at, step, part.steps.indexOfFirst { it.isSketch && it.user == step }, normal)
                trace("face menu step $step flat ${normal != null}")
            }
            if (found == makers) return@launch
            makers = found
            trace("makers ${found.sorted().joinToString(" ")}")
        }
    }

    /** Folders, names and hidden bodies; see Document::arrange() in C++. */
    fun arrange(command: String, done: String) {
        val part = current ?: return
        if (form != null) closeForm()
        change(part, done) { Native.arrange(it, command) }
        trace("arrange $command")
    }
    /** A tap on an entry of the browser selects what belongs to it, for the open command as well. */
    fun browse(item: BrowserItem) {
        val part = current ?: return
        if (sectioning && sketch == null && item.kind == "plane") { cutAlong(item); return }
        if (sketch != null || sheet != null || picture != null || measuring || sectioning || part.isMesh || item.kind == "canvas" || looking && item.step >= 0) return
        val at = part.browser.indexOf(item)
        val inside = part.browser.drop(at + 1).takeWhile { it.depth > item.depth }
        val entries = (if (item.kind == "body" || item.step >= 0) listOf(item) else inside.filter { it.kind == "body" }).filter { it.visible }.map { it.id }
        if (entries.isEmpty()) { part.say(if (item.visible) tr("{0} is empty", item.name) else tr("{0} is hidden", item.name)); return }
        launch {
            val ids = onKernel(part, null) { doc -> entries.flatMap { Native.idsOf(doc, it).toList() } } ?: return@launch
            if (part !== current || sketch != null) return@launch
            val f = form
            val role = f?.active
            val fits = when {
                f == null -> ids
                role == null -> emptyList()
                item.kind == "sketch" || item.kind == "svg" -> if (role.kinds and Native.AREAS != 0) ids.filter { it and Native.AREA_BIT != 0 } else if (role.key == "path") ids.filter { it and Native.CURVE_BIT != 0 } else emptyList()
                item.kind == "plane" -> if (role.kinds and Native.PLANES != 0) ids else emptyList()
                item.kind == "axis" -> if (role.key.startsWith("axis") || role.key == "to" || role.key == "from" && f.kind != Kind.Align) ids else emptyList()
                role.key in WHOLE_BODIES -> ids
                else -> emptyList() // it wants one face or line
            }
            if (fits.isEmpty()) { part.say(if (f == null) tr("Nothing of {0} is shown", item.name) else tr("{0} does not take {1} here", f.kind.title, item.name)); return@launch }
            val more = scene.holding || role?.adds == true
            val taken = item.id in browsed
            val now = if (!more) fits else if (taken) scene.selected - fits.toSet() else (scene.selected + fits).distinct()
            browsing = true
            if (f == null || role == null) scene.select(now) else { f.picks[role.key] = now.map(Int::toString); use(role); if (!scene.holding && !role.adds) advance() }
            browsing = false
            browsed = if (!more) setOf(item.id) else if (taken) browsed - item.id else browsed + item.id
            trace("browsed ${browsed.joinToString(" ")} items ${now.size}")
        }
    }
    /** What the eye of an entry says: bodies can be out of the way of a sketch altogether. */
    fun seen(item: BrowserItem) = item.visible && (sketch == null || scene.bodiesInSketch)
    fun canShow(item: BrowserItem) = current?.canEdit == true && (sketch == null || sketch?.finishing == false && (item.step < 0 || item.step != sketch?.step))
    private fun showInSketch(s: SketchSession, item: BrowserItem) {
        val on = !seen(item)
        if (on && !scene.bodiesInSketch) scene.showBodies(true)
        if (on == item.visible || s.part.busy) return
        s.part.busy = true
        launch {
            val result = onKernel(s.part, null) { (if (item.step >= 0) Native.history(it, if (on) Native.SHOW else Native.HIDE, item.step) else Native.arrange(it, "hide ${item.id} ${if (on) 0 else 1}")) to Snapshot(it) }
            s.part.busy = false
            val (error, after) = result ?: return@launch
            if (error != null) { s.part.tell(error); return@launch }
            refresh(s.part, after)
            touch(s.part)
            s.part.say(tr(if (on) "{0} shown" else "{0} hidden", item.name))
            if (shown === s.part) scene.contentChanged()
        }
    }
    fun showItem(item: BrowserItem) {
        sketch?.let { showInSketch(it, item); return }
        if (item.step >= 0) showSketch(item.step, !item.visible)
        else arrange("hide ${item.id} ${if (item.visible) 1 else 0}", tr(if (item.visible) "{0} hidden" else "{0} shown", item.name))
    }

    /** Changes or, behind the last one, adds a parameter. The answer is null, or what is wrong. */
    suspend fun setParameter(index: Int, name: String, text: String): String? = parameter { Native.setParameter(it, index, name.trim(), text.trim()) }
    suspend fun removeParameter(index: Int): String? = parameter { Native.removeParameter(it, index) }
    private suspend fun parameter(action: (Long) -> String?): String? {
        val part = current ?: return null
        if (!part.canEdit || sketch != null) return null
        part.busy = true
        val result = onKernel(part, null) { action(it) to Snapshot(it) }
        part.busy = false
        val (error, after) = result ?: return null
        if (error == null) changed(part, after, tr("Parameters changed"))
        return error
    }

    // ---- the 2D drawing -----------------------------------------------------------------

    fun openDrawing() {
        focusWanted = false
        closeMeasure()
        val part = current ?: return
        if (!part.canEdit || !part.hasBody || sketch != null || sheet != null || looking) return
        val closing = closeForm()
        sheet = Sheet(part)
        scene.covered = true
        launch {
            closing?.join()
            if (!part.hasDrawing) part.say(tr("Drawing created"))
            draw("open ${LocalDate.now()}|${part.name.replace('\n', ' ')}\n${settings.titleBlock}")
        }
    }
    fun closeDrawing() {
        sheet?.part?.sheet = null
        if (sheet == null) return
        sheet = null
        scene.covered = false
    }
    /** What the dimension tool would take there; x, y ... on the paper. Only the last place counts. */
    suspend fun edgeNear(s: Sheet, x: Float, y: Float, reach: Float): FloatArray? = onKernel(s.part, null) { Native.edgeNear(it, x, y, reach) }
    /** Sends a command of Document::draw(), or null to only look at the paper again. Only "open" has several lines. */
    fun draw(command: String?) {
        val s = sheet ?: return
        launch {
            val (error, paper, after) = onKernel(s.part, null) { h -> Triple(command?.let { Native.draw(h, if (it.startsWith("open ")) it else it.replace('\n', ' ')) }, Paper.read(h, true), Snapshot(h)) } ?: return@launch
            error?.let(s.part::tell)
            val had = s.part.hasDrawing
            refresh(s.part, after)
            if (paper == null) { if (sheet === s) closeDrawing(); return@launch } // its creation was undone, or there is no body
            val before = s.paper
            s.paper = paper
            if (command != null && (if (before == null) !had else before.text != paper.text)) touch(s.part) // also when the mode or the tab was changed meanwhile
            trace("sheet scale ${paper.scale} picks ${paper.picks} view ${paper.view} dimension ${paper.dimension} dimensions ${paper.held.count { it.dimension }}")
        }
    }

    // ---- the Picture tab ---------------------------------------------------------------

    fun openPicture() {
        focusWanted = false
        val part = current ?: return
        if (!part.canEdit || sketch != null || sheet != null || looking || picture != null) return
        closeMeasure()
        closeSection()
        closeForm()
        val p = part.picture ?: Picture(part).also { part.picture = it }
        p.open = true
        picture = p
        scene.covered = true
    }
    fun closePicture() {
        val p = picture ?: return
        p.open = false
        picture = null
        scene.covered = false
    }
    fun loadPicture(uri: Uri) = launch {
        val p = picture ?: return@launch
        val name = withContext(Dispatchers.IO) { displayName(uri) }
        val read = withTemp { temp -> withContext(Dispatchers.IO) { runCatching { copy(uri, temp); Picture.decode(temp).let { it to Native.transparent(it) } } } }
        read.onFailure { problem = "$name: ${core((if (it is IOException && it !is ImageDecoder.DecodeException) it.message else null) ?: "This is not a picture that Android can read.")}" }
        read.onSuccess { (bitmap, transparent) -> p.take(name, bitmap, transparent); trace("picture $name ${bitmap.width} x ${bitmap.height} transparent $transparent"); trace(p) }
    }
    /** Looks for the outlines again; while that takes longer than the next change, only the newest counts. */
    fun trace(p: Picture) {
        if (p.bitmap == null) return
        p.tracing = true
        if (p.tracer?.isActive == true) return
        p.tracer = scope.launch {
            var done: Any? = null
            while (true) {
                val bitmap = p.bitmap ?: break
                val options = p.options()
                val edit = p.edit
                val now = listOf(bitmap, options.toList(), edit.strokes)
                if (now == done) break
                done = now
                val strokes = p.strokes()
                p.outlines = withContext(Dispatchers.Default) {
                    val svg = arrayOfNulls<String>(1)
                    val about = DoubleArray(4)
                    Native.trace(bitmap, options, strokes, svg, about)?.let { Outlines(it, svg[0].orEmpty(), about) }
                }
            }
            p.tracing = false
            p.outlines?.let { trace("traced ${it.count} outlines ${it.curves} curves level ${it.level.toInt()} full ${it.full}") }
        }
    }
    /** Asks for a plane; the sketch on it gets the outlines. */
    fun pictureToSketch() {
        val p = picture ?: return
        val file = p.svg() ?: run { p.part.say(tr("The picture has no outlines")); return }
        if (!p.part.canEdit) return
        closePicture()
        launch { placeSvg(p.part, p.name, file, emptyList(), null) }
    }
    fun pictureOnPlane() {
        val p = picture ?: return
        val part = p.part
        if (!part.canEdit) return
        part.busy = true
        launch {
            val made = withContext(Dispatchers.Default) { runCatching { p.result() }.getOrNull() }
            val error = if (made == null) tr("This picture cannot be used.") else onKernel(part, null) { Native.offerPicture(it, made) }
            part.busy = false
            if (error != null) { problem = core(error); return@launch }
            if (current !== part || picture !== p) { onKernel(part, Unit) { Native.withdraw(it) }; return@launch }
            closePicture()
            open(Form(Kind.Canvas, offered = true).apply { values["width"] = Format.number(p.area.width * p.edit.mm) })
        }
    }

    // ---- the Render mode -------------------------------------------------------------

    fun openRender() {
        val part = current ?: return
        if (part.busy || !part.hasBody || sketch != null || sheet != null || looking) return
        closeMeasure()
        val closing = closeForm()
        val s = Studio(part)
        studio = s
        part.studio = s
        resetPicking()
        scene.select(emptyList())
        launch {
            closing?.join()
            onKernel(part, null) { Native.studio(it) }?.let(s::read)
            if (studio === s) showStudio()
        }
    }
    fun closeRender() {
        val s = studio ?: return
        closeSection()
        s.part.studio = null
        studio = null
        resetPicking()
        scene.select(emptyList())
        scene.setStudio(null)
    }

    // ---- 3D Print ---------------------------------------------------------------------

    private suspend fun <T> onPrint(p: PrintStudio, block: (Long) -> T): T? = withContext(kernel) { if (p.closed) null else block(p.handle) }
    private fun freePrint(p: PrintStudio) { p.part.print = null; p.job?.cancel(); scope.launch(kernel) { p.closed = true; Native.printFree(p.handle) } }

    fun openPrint() {
        val part = current ?: return
        if (part.busy || !part.hasBody || sketch != null || sheet != null || looking) return
        closeMeasure()
        closeSection()
        val closing = closeForm()
        launch {
            closing?.join()
            val handle = onKernel(part, 0L) { Native.printOpen(it) }
            if (handle == 0L) return@launch
            val p = PrintStudio(part, handle, settings.print.copy(push = PrintSetup().push))
            if (part !== current || part !in parts || sketch != null || sheet != null || looking) { freePrint(p); return@launch }
            print = p
            part.print = p
            part.say("") // the last message may speak of the size on the screen
            scene.select(emptyList())
            resetPicking()
            onPrint(p) { read(p, Native.printWays(it)); drawPrint(p) }
            if (part.print !== p) return@launch
            if (print === p && shown === part) { scene.setSection(null); scene.show(Native.printScene(handle)); p.seen = true } // else the change of tabs does it
            trace("print open")
            printChanged(p)
        }
    }
    fun closePrint() {
        val p = print ?: return
        print = null
        freePrint(p)
        scene.select(emptyList())
        resetPicking()
        if (shown === p.part) { scene.show(Native.scene(p.part.handle)); scene.setSection(p.part.section) }
        trace("print closed")
    }
    private fun read(p: PrintStudio, v: DoubleArray) {
        p.bend = v[0]
        p.grams = v[1]
        p.ways = v.drop(2).chunked(16).map { PrintWay(it[0].toInt(), it[1].toInt(), it[2], it[3], it[4], it[5], it[6], it.subList(7, 16).toList()) }
    }
    /** On the kernel thread. While faces are chosen, the part shows which ones they are. */
    private fun drawPrint(p: PrintStudio): Boolean =
        Native.printShow(p.handle, p.chosen, if (p.pick != null || p.problem != null) 0 else p.show.ordinal, p.supports, p.layers, p.setup.values(), p.held.toIntArray(), p.loaded.toIntArray())
    /** Calculates again, at once and with the newest values; what changes meanwhile comes right after it. */
    private fun printChanged(p: PrintStudio) { // also while another part is in view
        p.wanted = true
        if (p.job?.isActive == true) return
        p.job = launch {
            p.working = true
            while (p.wanted) {
                p.wanted = false
                val from = System.nanoTime()
                val (values, held, loaded) = Triple(p.setup.values(), p.held.toIntArray(), p.loaded.toIntArray())
                val (error, ways) = onPrint(p) { Native.printSolve(it, values, held, loaded) to Native.printWays(it) } ?: break
                if (p.part.print !== p) break
                p.problem = error?.let(::core)
                read(p, ways)
                trace("print solved in ${(System.nanoTime() - from) / 1_000_000} ms holds ${p.now?.holds?.toInt()} N${error?.let { ": $it" } ?: ""}")
                showPrintNow(p)
            }
            p.working = false
        }
    }
    private suspend fun showPrintNow(p: PrintStudio) {
        val moved = onPrint(p) { drawPrint(p) } ?: return
        if (print !== p || shown !== p.part) return
        if (moved) { scene.contentChanged(); scene.fit() } else scene.previewChanged(emptyList())
    }
    private fun showPrint() { val p = print ?: return; launch { showPrintNow(p) } }
    fun printSetup(setup: PrintSetup) {
        val p = print ?: return
        if (setup == p.setup) return
        p.setup = setup
        settings.print = setup
        printChanged(p)
    }
    fun printLook(show: PrintShow) { val p = print ?: return; p.pick = null; resetPicking(); p.show = show; trace("print shows $show"); showPrint() }
    fun printSupports() { val p = print ?: return; p.supports = !p.supports; showPrint() }
    fun printLayers() { val p = print ?: return; p.layers = !p.layers; if (p.layers && p.show == PrintShow.Bend) p.show = PrintShow.Plain; showPrint() }
    fun printChoose(key: Int) {
        val p = print ?: return
        p.pick = null
        resetPicking()
        p.chosen = key
        trace("print way $key ${p.now?.name}")
        showPrint()
    }
    /** From now on a tap on a face says where the part is held, where the force is, or what it lies on; null ends that. */
    fun printPick(pick: PrintPick?) {
        val p = print ?: return
        p.pick = pick
        resetPicking()
        scene.select(when (pick) { PrintPick.Held -> p.held; PrintPick.Loaded -> p.loaded; else -> emptyList() })
        p.part.say(when (pick) { PrintPick.Held -> tr("Tap the faces that are held"); PrintPick.Loaded -> tr("Tap the faces that the force pushes on"); PrintPick.Lay -> tr("Tap the flat face that lies on the plate"); null -> "" })
        showPrint()
    }
    fun printFaces(pick: PrintPick, faces: List<Int>) {
        val p = print ?: return
        if (pick == PrintPick.Held) p.held = faces else p.loaded = faces
        if (p.pick == pick && faces.isEmpty()) scene.select(emptyList())
        printChanged(p)
    }
    private fun printPicked(p: PrintStudio, ids: List<Int>) {
        val pick = p.pick ?: return
        val faces = ids.filter { kindOf(it) == Native.FACES }
        if (pick != PrintPick.Lay) { if (faces != if (pick == PrintPick.Held) p.held else p.loaded) printFaces(pick, faces); return }
        val face = faces.lastOrNull() ?: return
        launch {
            val key = onPrint(p) { h -> Native.printLay(h, face).also { if (it >= 0) read(p, Native.printWays(h)) } } ?: return@launch
            if (print !== p) return@launch
            if (key < 0) { p.part.say(tr("Only a flat face can lie on the plate")); scene.select(emptyList()) } else printChoose(key)
        }
    }

    fun showStudio() { if (studio?.part === shown) scene.setStudio(studio) }
    private fun chooseBodies(s: Studio, ids: List<Int>) {
        if (ids.isEmpty()) { s.bodies = emptySet(); return }
        launch {
            s.bodies = onKernel(s.part, emptySet()) { Native.bodiesOf(it, ids.toIntArray()).toSet() }
            trace("render bodies ${s.bodies.joinToString(" ")}")
        }
    }
    /** For the selected bodies, or for all of them */
    fun paint(paint: Paint) {
        val s = studio ?: return
        val part = s.part
        if (part.busy) return
        part.busy = true
        val bodies = if (s.bodies.isEmpty()) "-" else s.bodies.joinToString(",")
        launch {
            val result = onKernel(part, null) { Native.render(it, "paint $bodies $paint") to Snapshot(it) }
            part.busy = false
            val (error, after) = result ?: return@launch
            if (error != null) { part.tell(error); return@launch }
            s.own = paint
            refresh(part, after)
            if (!part.isMesh) touch(part)
            part.say("${s.about}: ${paint.material.title}")
            if (shown === part) scene.redraw()
            trace("painted $bodies $paint")
        }
    }
    /** Pixels in a millimetre of this screen, and whether the user has calibrated that */
    private var glass = 1f to false
    fun useGlass(pxPerMm: Float, measured: Boolean) { glass = pxPerMm to measured; scene.keepReal(pxPerMm) }
    /** The part as large as it is, when the screen has room for it */
    fun toggleRealSize() {
        val (pxPerMm, measured) = glass
        if (scene.real) { scene.fit(); return }
        val (w, h, roomW, roomH) = scene.room(pxPerMm)
        if (w > roomW || h > roomH) problem = tr("The part does not fit on this screen in its real size. From here it is {0} x {1} mm, and there is room for {2} x {3} mm.", Math.round(w), Math.round(h), roomW.toInt(), roomH.toInt())
        else showReal()
    }
    private fun showReal() {
        val (pxPerMm, measured) = glass
        scene.showReal(pxPerMm)
        current?.say(if (measured) tr("1 cm of the part is 1 cm on the screen") else tr("To be exact, calibrate the screen in Settings, General"))
    }
    /** The view from the start, in the real size when there is room for it */
    fun home() {
        scene.fit()
        if (scene.sketch == null && current?.hasBody == true && print == null && scene.fits(glass.first)) showReal()
    }
    /** Keeps light, shadow or background in the file, see Document::render() in C++. */
    fun studioChanged(command: String) {
        val s = studio ?: return
        showStudio()
        launch { if (onKernel(s.part, "") { Native.render(it, command) } == null && !s.part.isMesh) touch(s.part) }
    }

    fun savePicture() = makePicture { part, image ->
        val name = Library.clean(part.name).ifEmpty { "Picture" }
        if (!withContext(Dispatchers.IO) { runCatching { library.picture(name) { image.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrElse { trace("picture not saved: $it"); false } }) return@makePicture false
        part.say(tr("Picture saved to {0}", Library.PICTURES))
        true
    }
    /** Makes a picture for another app; [then] gets the file. */
    fun sharePicture(then: (File) -> Unit) = makePicture { part, image ->
        val file = withContext(Dispatchers.IO) { shareFile(part.name, ".png") }
        val done = withContext(Dispatchers.IO) { runCatching { FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false) }
        if (done) then(file)
        done
    }
    private fun makePicture(use: suspend (Part, Bitmap) -> Boolean) {
        val s = studio ?: return
        val view = scene.surface ?: return
        if (s.making || view.width < 1 || view.height < 1) return
        s.making = true
        s.part.say(tr("Making the picture…"))
        launch {
            val scale = PICTURE_SIZE.toDouble() / maxOf(view.width, view.height)
            val width = (view.width * scale).toInt()
            val height = (view.height * scale).toInt()
            val image = runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
            val drawn = image != null && suspendCancellableCoroutine<Boolean> { next -> view.picture(image) { next.resume(it) } }
            image?.setHasAlpha(s.backdrop == Studio.BACKDROPS.lastIndex)
            val done = image != null && drawn && use(s.part, image)
            image?.recycle()
            s.making = false
            if (!done) { s.part.say(""); problem = tr("The picture could not be made.") }
            trace("picture $width x $height $done")
        }
    }

    // ---- measuring -------------------------------------------------------------------

    fun openMeasure() {
        val part = current ?: return
        if (measuring || sketch != null || sheet != null || looking || part.busy) return
        val picked = scene.selected
        val closing = closeForm()
        launch {
            closing?.join()
            if (part !== current || form != null || sketch != null) return@launch
            measuring = true
            measured = null
            scene.watched = true
            scene.pickable(Native.ANYTHING or Native.POINTS, adding = true, boxes = false)
            if (closing == null && picked.isNotEmpty()) measure(picked)
        }
    }
    fun showSizes(on: Boolean) {
        if (on == sizing) return
        sizing = on
        scene.pinned = on
        trace("sizes $on")
        sizes = null
        if (form == null && sizesSeen || !on) resetPicking()
        if (on) { keepSizes(scene.selected); current?.say(if (scene.selected.isEmpty()) tr("Tap edges and faces to see their sizes on the part") else tr("Sizes stay on the part until you switch them off")) }
        else { sizeJob?.cancel(); if (form == null && !measuring && sketch == null) scene.select(emptyList()); for (p in parts) launch { onKernel(p, Unit) { Native.size(it, IntArray(0), -1) } } }
    }
    /** What was tapped now has its sizes on the part. */
    private fun keepSizes(ids: List<Int>) {
        val part = current ?: return
        val revision = Native.viewRevision(scene.handle)
        sizeJob?.cancel()
        sizeJob = launch { readSizes(part) { Native.size(it, ids.toIntArray(), revision) } }
        if (ids.size > MOST_SIZES) note(tr("Only the first {0} items have their sizes on the part.", MOST_SIZES), false)
    }
    private suspend fun readSizes(part: Part, first: (Long) -> Unit = {}): List<Int> {
        val answer = onKernel(part, null) { first(it); Native.sizes(it) } ?: return emptyList()
        if (!sizing || part !== current) return emptyList()
        sizes = Measured(answer.drop(1).toTypedArray())
        trace("sizes on the part: ${answer.drop(1).joinToString("; ") { it.substringAfterLast('\t') }}")
        return answer[0].trim().split(' ').filter { it.isNotEmpty() }.map(String::toInt)
    }
    /** The part has changed: the same items are found again, and are selected as before when no command needs the selection. */
    private fun renewSizes() {
        if (!sizing || !sizesSeen) return
        val part = current ?: return
        sizeJob?.cancel()
        sizeJob = launch {
            val ids = readSizes(part)
            if (part === current && sizesSeen && form == null && !sectioning && bench == null && shown === part && ids != scene.selected) scene.select(ids)
        }
    }
    fun closeMeasure() {
        closeSection()
        closeBench()
        if (!measuring) return
        measuring = false
        measured = null
        measureJob?.cancel()
        scene.watched = false
        resetPicking()
        scene.select(emptyList())
    }
    /** The third tap starts again, unless a finger holds the others. */
    private fun measure(ids: List<Int>) {
        val part = current ?: return
        measureJob?.cancel()
        if (ids.isEmpty()) { measured = null; return }
        if (ids.size == 3 && !scene.holding) { val last = ids.takeLast(1); scene.select(last); measure(last); return }
        val revision = Native.viewRevision(scene.handle)
        measureJob = launch {
            val answer = onKernel(part, null) { Native.measure(it, ids.toIntArray(), revision) } ?: return@launch
            if (!measuring) return@launch
            measured = Measured(answer)
            trace("measured ${answer.joinToString("; ").replace('\t', ' ')}")
        }
    }

    // ---- the Assemble tab --------------------------------------------------------------

    /** What is selected goes into it. */
    fun newComponent() {
        val part = current ?: return
        val ids = scene.selected.toIntArray()
        if (form != null) closeForm()
        change(part, tr("Component added")) { Native.arrange(it, "new component " + Native.bodiesOf(it, ids).joinToString(" ")) }
        trace("arrange new component")
    }
    fun toggleBench(tool: Command) {
        val part = current ?: return
        val same = bench?.tool == tool
        closeMeasure()
        if (same || part.busy || sketch != null) return
        val closing = closeForm()
        launch {
            closing?.join()
            if (part !== current || form != null || sketch != null || bench != null) return@launch
            val b = Bench(tool)
            bench = b
            trace("bench $tool")
            val picked = scene.selected.toIntArray()
            val revision = Native.viewRevision(scene.handle)
            val (joints, rows) = onKernel(part, null) { doc ->
                when (tool) {
                    Command.DriveJoints, Command.MotionLink -> Native.joints(doc) to emptyArray<String>()
                    Command.Interference -> emptyArray<String>() to Native.interference(doc)
                    Command.PartsList -> emptyArray<String>() to Native.partsList(doc)
                    Command.MassProperties -> { b.mass = Native.mass(doc, picked, revision); b.of = picked.isNotEmpty(); emptyArray<String>() to emptyArray<String>() }
                    else -> emptyArray<String>() to emptyArray<String>()
                }
            } ?: return@launch
            if (bench !== b) return@launch
            b.joints = joints.map(::JointInfo)
            b.rows = rows.map { it.split('\t') }
            trace("bench ${joints.size} joints, ${rows.joinToString("; ").replace('\t', ' ')}")
            if (tool == Command.Interference) scene.previewChanged(emptyList())
            if ((tool == Command.DriveJoints || tool == Command.MotionLink) && b.joints.isEmpty()) { part.say(tr("No joint here can move")); closeBench(); return@launch }
            b.first = (b.joints.firstOrNull { it.leader < 0 } ?: b.joints.firstOrNull())?.step ?: -1
            b.second = b.joints.firstOrNull { it.step != b.first }?.step ?: -1
            b.readLink()
            b.ready = true
            if (tool == Command.ExplodedView) { b.apart = 1f; explodeTo() }
        }
    }
    /** The view shows the parts where they are again. */
    fun closeBench() {
        if (bench == null) return
        bench = null
        benchWanted = false
        val part = current ?: return
        launch { if (onKernel(part, null) { Native.endPreview(it) } != null && shown === part && form == null) scene.previewChanged(emptyList()) }
    }
    /** Runs [step] with the newest values as long as there are new ones. */
    private fun follow(b: Bench, step: suspend (Part) -> Unit) {
        benchWanted = true
        if (benchJob?.isActive == true) return
        val part = current ?: return
        benchJob = launch { while (benchWanted && bench === b && current === part) { benchWanted = false; step(part) } }
    }
    private fun Bench.motion(): String = joint?.free.orEmpty().mapNotNull { m -> Form.number(values[m.key] ?: return@mapNotNull null)?.let { "${m.key}=$it" } }.joinToString("\n")
    /** Shows the joint where it was moved to; null: another joint was chosen, and all of them are where they were. */
    fun driveTo(joint: JointInfo?) {
        val b = bench ?: return
        if (joint == null) { b.values.clear(); b.contact = false }
        b.error = null
        follow(b) { part ->
            val step = b.first
            val spec = b.motion()
            val revision = Native.viewRevision(scene.handle)
            val reached = arrayOfNulls<String>(1)
            val error = onKernel(part, "") { if (spec.isEmpty()) { Native.endPreview(it); null } else Native.drive(it, step, spec, revision, true, reached) }
            if (error == "" || bench !== b || step != b.first) return@follow
            b.error = error
            b.contact = reached[0]?.startsWith("Contact") == true
            if (b.contact && !benchWanted) for (m in reached[0].orEmpty().split('\t').drop(1).chunked(2)) if (m[0] in b.values) b.values[m[0]] = Format.number(m[1].toDouble())
            trace("driven ${error ?: spec.replace('\n', ' ')}${if (b.contact) " contact" else ""}")
            scene.previewChanged(emptyList())
        }
    }
    fun keepDrive() {
        val b = bench ?: return
        val part = current ?: return
        val spec = b.motion()
        if (spec.isEmpty()) { closeBench(); return }
        val step = b.first
        val revision = Native.viewRevision(scene.handle)
        benchWanted = false
        change(part, tr("{0} moved", b.joint?.label ?: tr("Joint"))) { Native.drive(it, step, spec, revision, false, arrayOfNulls(1)).also { e -> if (e != null) b.error = e } }
    }
    /** The window stays open, so that several sizes can be looked at one after another. */
    fun configure(command: String, done: String) {
        val part = current ?: return
        val b = bench ?: return
        if (!part.canEdit) return
        part.busy = true
        launch {
            val result = onKernel(part, null) { Native.configure(it, command) to Snapshot(it) }
            part.busy = false
            val (error, after) = result ?: return@launch
            b.error = error
            if (error != null) return@launch
            changed(part, after, done)
            trace("configure $command")
            if (part === current && form == null) bench = b
        }
    }
    fun fold(command: String, done: String) {
        val part = current ?: return
        if (form != null) closeForm()
        change(part, done) { Native.fold(it, command) }
        trace("fold $command")
    }
    fun showAll(kind: String, on: Boolean, done: String) {
        val part = current ?: return
        if (form != null) closeForm()
        change(part, done) { Native.showAll(it, kind, on) }
        trace("show all $kind $on")
    }
    fun keepLink(ends: Boolean) {
        val b = bench ?: return
        val part = current ?: return
        change(part, if (ends) tr("Motion link removed") else tr("Joints linked")) { Native.link(it, b.first, b.second, if (ends) "" else (Form.number(b.a) ?: 1.0).toString(), (Form.number(b.b) ?: 1.0).toString()) }
    }
    fun explodeTo() {
        val b = bench ?: return
        follow(b) { part -> val by = b.apart.toDouble(); onKernel(part, Unit) { Native.explode(it, by) }; if (bench === b) scene.previewChanged(emptyList()) }
    }

    // ---- Section Analysis ------------------------------------------------------------

    /** The button at the bottom: opens and closes the window. In a sketch it only takes a section away. */
    fun toggleSection() {
        val part = current ?: return
        when {
            sketch != null -> cut(null)
            sectioning -> closeSection()
            sheet == null && !part.busy && part.hasBody -> {
                val closing = closeForm()
                closeMeasure()
                launch {
                    closing?.join()
                    if (part !== current || form != null || sketch != null) return@launch
                    val before = part.section
                    if (before == null) cutAlong("XZ") else scene.reach(before.x, before.y, before.z).let { cut(before.copy(low = it.start, high = it.endInclusive, at = before.at.coerceIn(it))) } // the part may have another size now
                    sectioning = true
                    scene.pickable(if (studio == null) Native.FACES or Native.PLANES else Native.FACES)
                    scene.select(emptyList())
                }
            }
        }
    }
    fun closeSection() {
        if (!sectioning) return
        sectioning = false
        resetPicking()
    }
    fun cut(section: Section?) {
        val part = current ?: return
        if (part.section == section) return
        part.section = section
        scene.setSection(section)
    }
    /** Through the middle of the part, and the half in front is taken away. */
    fun cutAlong(plane: String) {
        val n = when (plane) { "XY" -> floatArrayOf(0f, 0f, 1f); "XZ" -> floatArrayOf(0f, 1f, 0f); else -> floatArrayOf(1f, 0f, 0f) }
        cutThrough(plane, n, null)
    }
    /** At the place [at], or through the middle when that is not inside the part; the half in front is taken away. */
    private fun cutThrough(plane: String, n: FloatArray, at: Float?) {
        val eye = scene.towardsEye()
        val side = if (n[0] * eye[0] + n[1] * eye[1] + n[2] * eye[2] < 0) -1f else 1f
        val reach = scene.reach(n[0] * side, n[1] * side, n[2] * side)
        val whole = Section(plane, n[0] * side, n[1] * side, n[2] * side, reach.start, reach.endInclusive, reach.endInclusive, true)
        val here = at?.times(side)
        cut(if (here != null && here > reach.start + 0.001f && here < reach.endInclusive - 0.001f) whole.copy(at = here)
            else whole.deep(Format.number(whole.size / 2.0).toFloatOrNull() ?: 0f))
    }
    /** Along a flat face or a construction plane */
    private fun cutAlongFace(id: Int) {
        val part = current ?: return
        val revision = Native.viewRevision(scene.handle)
        launch {
            val face = onKernel(part, null) { Native.facePlane(it, id, revision) }
            if (!sectioning || part !== current) return@launch
            scene.select(emptyList())
            if (face == null) part.say(tr("A section needs a flat face or a plane")) else cutThrough(tr(if (kindOf(id) == Native.PLANES) "Plane" else "Face"), face, face[3])
        }
    }
    /** Along a construction plane of the browser, also when it is hidden */
    fun cutAlong(plane: BrowserItem) {
        val part = current ?: return
        launch {
            val found = onKernel(part, null) { Native.stepPlane(it, plane.step) }
            if (!sectioning || part !== current) return@launch
            if (found == null) part.say(tr("{0} cannot be used", plane.name)) else cutThrough(plane.name, found, found[3])
        }
    }

    // ---- windows of commands ---------------------------------------------------------

    /** [first] are values that the window begins with. */
    fun start(kind: Kind, first: Map<String, String> = emptyMap()) {
        val part = current ?: return
        if (sketch != null) { startFromSketch(part, kind, first); return }
        val f = form
        if (part.canEdit && f?.kind == kind && f.step == -1 && first["operation"] != null && (first["operation"] == "cut") != (f.values["operation"] == "cut")) { // the same window goes on, and its size counts the other way
            f.values["operation"] = first.getValue("operation")
            f.values["distance"]?.let { if (it.trim().startsWith("-") != (first["operation"] == "cut")) f.values["distance"] = Form.flipped(it) }
            f.searches = first["operation"] == "cut"
        }
        if (!part.canEdit || form?.kind == kind && form?.step == -1) return
        val editing = (form?.step ?: -1) >= 0
        val picked = if (editing) emptyList() else scene.selected // ids of the edited step mean something else
        val closing = closeForm()
        if (editing) launch { closing?.join(); start(part, kind, picked, first) } else start(part, kind, picked, first)
    }
    /** Finishes the sketch and goes on with the areas that are selected in it. */
    private fun startFromSketch(part: Part, kind: Kind, first: Map<String, String>) {
        val areas = Native.sketchAreas(scene.handle)
        val edited = sketch?.step ?: return
        if (areas.isEmpty()) return
        launch {
            if (!leaveSketch() || current !== part) return@launch
            val step = if (edited < 0) part.step else edited
            val (ids, after) = onKernel(part, null) { Native.areaIds(it, step, areas) to Snapshot(it) } ?: return@launch // shows a sketch that was used before
            if (current !== part) return@launch
            refresh(part, after)
            scene.contentChanged()
            trace("areas of the sketch ${ids.size}")
            start(part, kind, ids.toList(), first)
        }
    }
    private fun start(part: Part, kind: Kind, picked: List<Int>, first: Map<String, String>) {
        if (part !== current || form != null) return
        val next = Form(kind)
        next.values.putAll(first)
        next.searches = first["operation"] == "cut"
        kind.roles.firstOrNull()?.let { role ->
            var fitting = picked.filter { role.kinds and kindOf(it) != 0 }
            if (fitting.isEmpty() && role.kinds and Native.AREAS != 0 && part.areas == 1) fitting = listOf(Native.AREA_BIT or 1) // there is no other
            if (fitting.isEmpty() && role.key == "body" && part.browser.count { it.kind == "body" } == 1) fitting = listOf(1) // any face stands for the only body
            next.picks[role.key] = fitting.map(Int::toString)
            if (kind.roles.any { it.key == "feature" }) next.picks["feature"] = picked.filter { kindOf(it) == Native.FACES }.map(Int::toString) // for when the choice goes from bodies to features
            val other = kind.roles.getOrNull(1)
            if (fitting.size == 2 && (other?.key == "plane2" || other?.key == "to")) { next.picks[role.key] = listOf("${fitting[0]}"); next.picks[other.key] = listOf("${fitting[1]}") }
        }
        open(next)
        if (kind == Kind.Sketch) beginIfPicked() else advance()
    }
    /** Opens the window of a step; the view shows the part as it was before that step. */
    fun editStep(step: Int, offered: Boolean = false) {
        val part = current ?: return
        val kind = Kind.of(part.steps.getOrNull(step)?.kind ?: return) ?: return
        if (!part.canEdit || sketch != null || looking) return
        closeForm()
        part.busy = true
        launch {
            val result = onKernel(part, null) { (Native.edit(it, step) to Native.describe(it, step)) to Snapshot(it) }
            part.busy = false
            val (answer, after) = result ?: return@launch
            answer.first?.let { part.tell(it); return@launch }
            refresh(part, after)
            if (current !== part) { onKernel(part, Unit) { Native.endEdit(it) }; return@launch }
            scene.contentChanged()
            open(Form(kind, step, offered).apply { read(answer.second) })
        }
    }
    private fun open(next: Form) {
        closeMeasure()
        form = next
        preview = Preview()
        pull = null
        longest = 0
        scene.watched = next.kind.pulls
        trace("form ${next.kind.id} ${next.step}")
        use(next.active)
        if (next.kind in FROM_SKETCHES) scene.overview()
    }
    /** Taps in the view go into this field from now on. */
    fun use(role: Role?) {
        val f = form ?: return
        f.active = role
        scene.pickable((role?.kinds ?: 0) or if (f.kind == Kind.Sketch || f.kind == Kind.Svg) Native.ORIGIN else 0, role?.adds == true)
        scene.select(Form.ids(f.picks[role?.key]), f.roles.filter { it !== role }.flatMap { Form.ids(f.picks[it.key]) })
    }
    /** A choice can ask for one more selection, or for one less. */
    fun rolesChanged() {
        val f = form ?: return
        val asked = f.roles.firstOrNull { !it.optional && f.picks[it.key].isNullOrEmpty() }
        if (asked != null && !f.picks[f.active?.key].isNullOrEmpty()) use(asked) else if (f.active != null && f.active !in f.roles) use(f.roles.firstOrNull())
    }
    /** A plane of the tree: for the open command if it takes one, else for a new sketch */
    fun usePlane(name: String) {
        val f = form
        val role = f?.roles?.let { all -> all.firstOrNull { it === f.active && it.fixed.any { p -> p.first == name } } ?: all.firstOrNull { it.fixed.any { p -> p.first == name } } }
        if (role != null) { pickFixed(role, name); return }
        if (f != null || sketch != null) return
        scene.clearSelection()
        start(Kind.Sketch)
        form?.takeIf { it.kind == Kind.Sketch }?.let { pickFixed(it.kind.roles[0], name) }
    }
    fun pickFixed(role: Role, name: String) {
        val f = form ?: return
        f.picks[role.key] = listOf(name)
        use(role)
        if (f.kind == Kind.Sketch) beginIfPicked() else advance()
    }
    private fun kindOf(id: Int) = when {
        id and Native.EDGE_BIT != 0 -> Native.EDGES
        id and Native.AREA_BIT != 0 -> Native.AREAS
        id and Native.CURVE_BIT != 0 -> Native.CURVES
        id and Native.PLANE_BIT != 0 -> Native.PLANES
        else -> Native.FACES
    }
    private fun picked(ids: List<Int>) {
        if (!browsing) browsed = emptySet()
        findMakers(ids)
        if (scene.projecting) { if (ids.isNotEmpty()) project(ids); return }
        if (measuring) { measure(ids); return }
        if (sectioning) { ids.lastOrNull()?.let(::cutAlongFace); return }
        studio?.let { chooseBodies(it, ids); return }
        print?.let { printPicked(it, ids); return }
        if (form == null && sizesSeen && !scene.quiet) keepSizes(ids)
        val f = form ?: return
        val role = f.active ?: return
        ids.firstNotNullOfOrNull(Native::originOf)?.let { trace("origin plane $it"); pickFixed(role, it); return }
        val before = f.picks[role.key].orEmpty()
        if (ids.isEmpty() && Form.ids(before).isEmpty()) return // a plane or axis was chosen by name
        val now = ids.map(Int::toString)
        if (now == before) return
        f.picks[role.key] = now
        if (ids.isEmpty()) return
        if (f.kind == Kind.Sketch) beginIfPicked() else if (!scene.holding && !role.adds) advance()
    }
    /** After the first field is filled, taps go into the next empty one. */
    private fun advance() {
        val f = form ?: return
        if (f.picks[f.active?.key].isNullOrEmpty()) return
        val next = f.roles.firstOrNull { !it.optional && f.picks[it.key].isNullOrEmpty() } ?: return
        use(next)
        if (f.kind != Kind.Revolve || next.key != "axis") return
        val part = current ?: return
        launch { // the centreline of the sketch is meant to be the axis
            val axis = onKernel(part, 0) { Native.centreOf(it, Form.ids(f.picks["profile"]).toIntArray()) }
            if (axis == 0 || form !== f || !f.picks[next.key].isNullOrEmpty()) return@launch
            f.picks[next.key] = listOf(axis.toString())
            if (f.active === next) use(next)
        }
    }

    fun confirm() {
        val f = form ?: return
        val part = current ?: return
        if (!f.ready || preview.failed) return
        if (f.kind == Kind.Sketch && f.step < 0) { beginIfPicked(); return }
        val spec = f.spec()
        val revision = Native.viewRevision(scene.handle)
        stopPreview()
        change(part, if (f.step < 0) null else tr("{0} changed", f.kind.title)) { Native.apply(it, f.step, spec, revision, false) }
    }
    /** Closes the window; with [undone] the part looks as if nothing had happened. */
    fun closeForm(undone: Boolean = true): Job? {
        val f = form ?: return null
        form = null
        pull = null
        scene.watched = false
        stopPreview()
        preview = Preview()
        resetPicking()
        val part = current ?: return null
        if (!undone) return null
        scene.select(emptyList())
        return scope.launch {
            val after = onKernel(part, null) { Native.endPreview(it); if (f.offered) Native.withdraw(it); if (f.step >= 0) Native.endEdit(it); if (Native.darken(it) || f.step >= 0) Snapshot(it) else null }
            if (after != null) refresh(part, after)
            if (shown === part) { if (after != null) scene.contentChanged() else scene.previewChanged(emptyList()) }
        }
    }
    private fun resetPicking() { usualPicking(); if (sizing) renewSizes() }
    private fun usualPicking() = print.let { if (it != null) scene.pickable(if (it.pick != null) Native.FACES else 0, adding = it.pick == PrintPick.Held || it.pick == PrintPick.Loaded, boxes = false) else scene.pickable(if (studio != null) Native.FACES else Native.ANYTHING, adding = sizing && studio == null, boxes = studio == null) }
    private fun stopPreview() { wanted = false; onlySelection = false; previewJob?.cancel(); limitJob?.cancel(); waitJob?.cancel() }

    /**
     * Shows the result with the newest values. A preview that is being made is still shown when it is ready, so that
     * the part follows an arrow all the time; what was entered meanwhile comes right after it.
     */
    fun showPreview() {
        val f = form ?: return
        val part = current ?: return
        limitJob?.cancel()
        waitJob?.cancel()
        if (scene.holding && f.kind.roles.isNotEmpty() && f.kind != Kind.Sketch) { // several are being selected: only the selection is shown
            showSelection(part)
            if (scene.assumed) waitJob = launch { delay(SELECTING_MS); makePreview(f, part) }
        } else makePreview(f, part)
    }
    private fun showSelection(part: Part) {
        wanted = false
        previewJob?.cancel()
        preview = Preview()
        pull = null
        if (onlySelection) return
        onlySelection = true
        trace("preview only the selection")
        launch { if (onKernel(part, null) { Native.endPreview(it) } != null && shown === part && onlySelection) scene.previewChanged(emptyList()) }
    }
    private fun makePreview(f: Form, part: Part) {
        onlySelection = false
        wanted = true
        if (previewJob?.isActive == true) return
        previewJob = launch { while (wanted && form === f && current === part) { wanted = false; previewOnce(f, part) } }
    }
    private suspend fun previewOnce(f: Form, part: Part) {
        val expressions = f.kind.fields.filter { it is Size && it.shown(f.values) }.associate { it.key to f.values[it.key].orEmpty() }.filter { Form.number(it.value) == null }
        val spec = f.spec()
        val revision = Native.viewRevision(scene.handle)
        val sketch = f.kind == Kind.Sketch
        val other = if (f.searches && f.ready) Form.flipped(f.values["distance"].orEmpty()) else null
        if (f.ready) f.searches = false
        var turned = false
        val (error, results, arrow) = onKernel(part, null) { doc ->
            val error = when {
                f.ready && !sketch -> {
                    val soon = pulling && longest > 60 && (f.kind == Kind.Extrude || f.kind == Kind.Svg) && Native.pulled(doc, f.step, spec, revision) == null
                    val from = SystemClock.uptimeMillis()
                    if (soon) null else Native.apply(doc, f.step, spec, revision, true).also { longest = maxOf(longest, SystemClock.uptimeMillis() - from) }?.let { wrong -> // the body can be on the other side of the sketch
                        turned = other != null && Native.apply(doc, f.step, f.spec("distance" to other), revision, true) == null
                        if (turned) null else wrong
                    }
                }
                else -> { Native.endPreview(doc); null }
            }
            Triple(error, expressions.mapValues { Native.evaluate(doc, it.value) }, if (f.ready && f.kind.pulls) Native.pull(doc) else null)
        } ?: return
        f.results = results
        if (turned && f.spec() == spec) f.values["distance"] = other.orEmpty() // not when something else was entered meanwhile
        pull = arrow ?: pull.takeIf { pulling } // else the arrow would be gone from under the finger
        trace("preview ${error ?: "shown"}")
        if (error == null) { preview = Preview(); scene.previewChanged(emptyList()); return }
        val limited = f.kind.limit != null && !wanted && (f.kind != Kind.Extrude || (Form.number(f.values["taper"].orEmpty()) ?: f.results["taper"] ?: 0.0) != 0.0)
        preview = Preview(error, searching = limited)
        if (limited) limitJob = launch { findLimit(f, part, error, revision) } else scene.previewChanged(emptyList())
    }
    /** Which items are in the way, and how large may the value be? */
    private suspend fun findLimit(f: Form, part: Part, error: String, revision: Int) {
        val key = f.kind.limit
        val role = f.kind.roles.firstOrNull()
        val value = key?.let { Form.number(f.values[it].orEmpty()) ?: f.results[it] }
        val ids = Form.ids(f.picks[role?.key])
        val sign = if ((value ?: 0.0) < 0) -1 else 1
        if (role == null || value == null || value.isNaN() || value == 0.0 || value < 0 && f.kind != Kind.Extrude || ids.isEmpty()) { preview = Preview(error); scene.previewChanged(emptyList()); return }
        suspend fun works(items: List<Int>, v: Double): Boolean {
            val spec = f.spec(key to (v * sign).toString(), role.key to items.joinToString(" "))
            return onKernel(part, false) { Native.works(it, f.step, spec, revision) }
        }
        scene.previewChanged(ids)
        if (ids.size in 2..20 && f.kind != Kind.Extrude && f.kind != Kind.Shell) { // which of them are in the way?
            val wrong = ids.filter { !works(listOf(it), value) }
            if (wrong.isNotEmpty()) scene.previewChanged(wrong)
        }
        var good = 0.0
        var bad: Double = kotlin.math.abs(value)
        val asked = bad
        if (f.kind == Kind.Extrude && !works(ids, 1e-3)) { preview = Preview(error); scene.previewChanged(emptyList()); return } // something else is wrong
        /** Finds two neighbours on a grid with so many values for each millimetre: one that works and one that does not. */
        suspend fun closeIn(grid: Double) {
            while (true) {
                val low = kotlin.math.floor(good * grid + 1e-6) + 1
                val high = kotlin.math.ceil(bad * grid - 1e-6) - 1
                if (high < low) return
                val v = kotlin.math.floor((low + high) / 2) / grid
                if (works(ids, v)) good = v else bad = v
            }
        }
        if (f.kind == Kind.Shell) { // walls meet at a few distances only, which the body tells: much sooner than trying all sizes
            val near = 0.01
            val at = onKernel(part, DoubleArray(0)) { Native.shellLimits(it, f.step) }.filter { it <= asked + near / 2 }
            var low = -1
            var high = at.size
            while (high - low > 1) {
                val k = (low + high) / 2
                if (works(ids, at[k] - near)) { low = k; good = at[k] - near } else { high = k; bad = at[k] - near }
            }
            if (low >= 0) preview = Preview(error, searching = true, largest = good)
            if (low >= 0 && good + 2 * near < bad) { if (works(ids, good + 2 * near)) good += 2 * near else bad = good + 2 * near }
        }
        // Mostly somebody enters a round number, which itself is just too much.
        if (f.kind != Kind.Shell && works(ids, bad - Limit.STEP)) good = bad - Limit.STEP
        else if (f.kind == Kind.Shell && good > 0 && bad - good < 0.0201) Unit
        else {
            closeIn(10.0)
            // Some sizes fail although larger ones are possible.
            if (f.kind != Kind.Shell && f.kind != Kind.Extrude) for (k in listOf(1.1, 1.3, 1.6, 2.0, 3.0)) {
                val v = good * k
                if (good <= 0 || v >= asked) break
                if (v > bad && works(ids, v)) { good = v; bad = asked; closeIn(10.0) }
            }
            for (grid in listOf(100.0, 1000.0)) {
                if (grid > 100 && good >= 0.5) break // nobody needs it closer than a hundredth
                if (good > 0) preview = Preview(error, searching = true, largest = sign * good)
                if (f.kind != Kind.Shell && bad < asked && works(ids, bad - Limit.STEP)) { good = bad - Limit.STEP; break }
                closeIn(grid)
            }
        }
        preview = if (good <= 0) Preview(error) else Preview(error, largest = sign * good)
        trace("largest ${preview.largest}")
    }

    // ---- sketches ----------------------------------------------------------------------

    private fun beginIfPicked() {
        val f = form ?: return
        if (f.step >= 0 || !f.ready) return
        val spec = f.spec()
        val revision = Native.viewRevision(scene.handle)
        openSketch(-1) { doc, error -> Native.beginSketch(doc, spec, revision, error) }
    }
    fun editSketch(step: Int) = openSketch(step) { doc, error -> Native.editSketch(doc, step, error) }
    private fun openSketch(step: Int, begin: (Long, Array<String?>) -> Long) {
        val part = current ?: return
        if (!part.canEdit || sketch != null || looking) return
        if (step >= 0) closeForm()
        closeMeasure()
        part.busy = true
        launch {
            val error = arrayOfNulls<String>(1)
            val result = onKernel(part, null) { begin(it, error) to Snapshot(it) }
            part.busy = false
            val (opened, after) = result ?: return@launch
            if (opened == 0L) {
                part.tell(error[0].orEmpty())
                form?.let { it.active?.let { role -> it.picks[role.key] = emptyList(); use(role) } }
                return@launch
            }
            val on = form.takeIf { step < 0 }
            closeForm(false)
            refresh(part, after)
            sketch = SketchSession(part, step, on)
            scene.contentChanged()
            scene.openSketch(opened, !settings.penMode)
            sketch?.version = scene.sketch?.version ?: 0
            guide()
        }
    }
    private fun guide() { sketch?.run { part.say(if (step < 0) tr("Draw with the tools above, then {0}", Command.Finish.title) else tr("Editing {0}", part.steps[step].label)) } }
    /** What was said in the language before goes away, and what helps now is said again. */
    fun useLanguage(new: Language) {
        if (new == spoken) return
        spoken = new
        parts.forEach { it.say("") }
        guide()
    }
    private var spoken = Texts.language
    private fun sketched(changed: Boolean, message: String?) {
        val s = sketch ?: return
        message?.let(s.part::tell)
        if (message != null && scene.sketch?.tool == Command.CONSTRAIN) note(core(message), false)
        if (changed) touch(s.part)
    }
    fun finishSketch() { scope.launch { leaveSketch() } }
    /** Puts the drawing into the timeline; false when that was not possible and the sketch is still open. */
    private suspend fun leaveSketch(): Boolean {
        val s = sketch ?: return true
        if (s.finishing) return false
        if (scene.sketch?.tool == Command.Spline.tool) scene.sketchDo(Native.SKETCH_SIZES_DONE) // what has been tapped of it belongs to the drawing
        s.finishing = true
        val state = scene.sketch
        val same = state != null && state.version == s.version
        val text = scene.drawingText()
        var drop = false
        var empty = false
        val result = onKernel(s.part, null) {
            empty = (s.step < 0 || !same) && Native.emptySketch(it, text)
            drop = empty || s.step >= 0 && same
            val error = if (drop) { Native.cancelSketch(it); if (empty && s.step >= 0) Native.history(it, Native.DELETE, s.step) else null } else Native.finishSketch(it, text)
            error to Snapshot(it)
        }
        s.finishing = false
        if (result == null || sketch !== s) return true
        val (error, after) = result
        if (error != null) { s.part.tell(error); return false }
        sketch = null
        scene.closeSketch()
        if (empty && s.step >= 0) changed(s.part, after, tr("The empty sketch was left out"))
        else if (drop) { refresh(s.part, after); s.part.say(if (s.step < 0) tr("The empty sketch was left out") else tr("Sketch unchanged")); scene.contentChanged() }
        else changed(s.part, after, if (s.step < 0) null else tr("Sketch changed"))
        return true
    }
    private fun project(ids: List<Int>) {
        val s = sketch ?: return
        val drawing = arrayOf<String?>(scene.drawingText())
        val revision = Native.viewRevision(scene.handle)
        val whole = scene.projectsBodies
        scope.launch {
            val error = onKernel(s.part, null) { Native.project(it, (if (whole) listOf(0) + ids else ids).toIntArray(), revision, drawing) }
            if (sketch !== s) return@launch
            trace("projected ${ids.size} whole $whole ${error ?: "ok"}")
            if (error == null) drawing[0]?.let(scene::replaceDrawing) else s.part.tell(error)
            if (scene.projecting) scene.select(emptyList())
        }
    }
    /** Backups and files get what is drawn at the moment, too. */
    private suspend fun keepDrawing(part: Part) {
        if (sketch?.part !== part) return
        val text = scene.drawingText()
        onKernel(part, Unit) { Native.draft(it, text) }
    }

    // ---- files -------------------------------------------------------------------

    private val resolver get() = context.contentResolver
    private val library = Library(context.contentResolver)

    suspend fun savedFiles(): List<SavedFile> = withContext(Dispatchers.IO) { runCatching(library::files).getOrDefault(emptyList()) }

    /** Saves what the window is about, into [old] or into a new file. */
    /** Folders elsewhere that the user has given before */
    suspend fun places(): List<Place> = withContext(Dispatchers.IO) { runCatching { Place.all(resolver) }.getOrDefault(emptyList()) }
    suspend fun look(place: Place, folder: String): Place.Content? = withContext(Dispatchers.IO) { place.look(folder) }
    suspend fun makeFolder(place: Place, folder: String, name: String): Boolean = withContext(Dispatchers.IO) { place.makeFolder(folder, name) }
    /** The user has chosen this folder in Android's window; the one for files goes on with it. */
    fun usePlace(tree: Uri) = launch {
        val place = withContext(Dispatchers.IO) { if (keepAccess(tree)) runCatching { Place(resolver, tree) }.getOrNull() else null }
        if (place == null) { problem = tr("This folder cannot be used. Choose another one."); return@launch }
        files?.place = place
        trace("place ${place.name}")
    }
    fun saveInto(window: FileWindow, folder: String, name: String, old: Uri?) {
        val part = window.part ?: return
        val place = window.place
        launch {
            val uri = old ?: withContext(Dispatchers.IO) { if (place != null) place.create(folder, name) else runCatching { library.create(folder, name) }.getOrNull() }
            if (uri == null) { problem = tr("Android does not allow a file with this name here. Try another name, or Other Place."); return@launch }
            var done = false
            if (window.output == null) saveNow(part, uri, false) { done = true; if (window.thenClose) close(part) }
            else done = exportNow(part, uri, window.output, window.quality)
            if (!done && old == null) withContext(Dispatchers.IO) { if (place != null) Place.drop(resolver, uri) else library.drop(uri) }
        }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return name ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Part"
    }
    private fun keepAccess(uri: Uri): Boolean {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return runCatching { resolver.takePersistableUriPermission(uri, both) }
            .recoverCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
    }
    private suspend fun <T> withTemp(block: suspend (File) -> T): T {
        val temp = File(context.cacheDir, "file-${UUID.randomUUID()}")
        try { return block(temp) } finally { temp.delete() }
    }

    fun addFont(uri: Uri) = launch {
        val name = withContext(Dispatchers.IO) { displayName(uri) }
        val font = withTemp { temp -> withContext(Dispatchers.IO) { runCatching { copy(uri, temp); Letters.add(temp, name) } } }
        font.onFailure { problem = "$name: ${core(it.message.orEmpty())}" }
        font.onSuccess { Letters.added(it); newFont = it; trace("font $it") }
    }

    fun openSvg(uri: Uri) = launch {
        val name = withContext(Dispatchers.IO) { displayName(uri) }
        val file = withTemp { temp -> withContext(Dispatchers.IO) { runCatching { copy(uri, temp); if (temp.length() > 20 shl 20) throw IOException("This SVG is too large."); temp.readBytes() } } }
        val part = current ?: return@launch
        val s = sketch
        if (s == null && !part.canEdit || looking) return@launch
        val f = form
        // It lies where the open sketch does, which is finished first, or where a plane is selected
        val picked = if (s != null) s.on?.picks?.get("plane").orEmpty() else if (f != null && f.step >= 0) emptyList() else scene.selected.filter { kindOf(it) == Native.PLANES || kindOf(it) == Native.FACES }.take(1).map(Int::toString)
        val svg = file.getOrElse { problem = "$name: ${core(it.message ?: "The file cannot be read.")}"; return@launch }
        placeSvg(part, name.removeSuffix(".svg").removeSuffix(".SVG"), svg, picked, s)
    }
    /** Opens the window for a drawing; the sketch [s] that is open is finished first. */
    private suspend fun placeSvg(part: Part, name: String, svg: ByteArray, picked: List<String>, s: SketchSession?) {
        closeForm()?.join() // it would withdraw the drawing
        val size = DoubleArray(3)
        val read = onKernel(part, null) { Native.offerSvg(it, svg, name, size) }
        trace("svg $name: ${read ?: "${Format.number(size[0])} x ${Format.number(size[1])}"}")
        if (read != null) { problem = "$name: ${core(read)}"; return }
        if (s != null && !leaveSketch() || current !== part) { onKernel(part, Unit) { Native.withdraw(it) }; return }
        if (sketch != null || form != null || looking) { onKernel(part, Unit) { Native.withdraw(it) }; return }
        open(Form(Kind.Svg, offered = true).apply {
            values["width"] = Format.number(size[0])
            s?.on?.values?.get("offset")?.let { values["offset"] = it }
            picks["plane"] = picked
        })
        if (size[2] != 0.0) part.say(tr("The texts of this SVG were left out. Turn them into paths to draw them too."))
    }

    /** [lent]: another app shows its file, and perhaps only this once. */
    fun open(uri: Uri, lent: Boolean = false) = launch {
        parts.toList().firstOrNull { p -> withContext(Dispatchers.IO) { Place.same(resolver, p.uri, uri) } }?.let { select(it); return@launch }
        val (kept, name) = withContext(Dispatchers.IO) { keepAccess(uri) to displayName(uri) }
        current?.say(tr("Opening {0}…", name))
        val error = arrayOfNulls<String>(1)
        val handle = withTemp { temp ->
            // Copied first: a file from the cloud may take long and must not hold up the kernel.
            val copied = withContext(Dispatchers.IO) { runCatching { copy(uri, temp) } }
            copied.exceptionOrNull()?.let { error[0] = it.message; return@withTemp 0L }
            withContext(kernel) { ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { Native.open(it.fd, error) } }
        }
        if (handle == 0L) {
            current?.say("")
            problem = "$name: ${core(error[0].orEmpty())}"
            recent.removeAll { it.uri == uri }
            saveRecent()
            return@launch
        }
        val part = add(handle, baseName(name))
        val (native, note) = withContext(kernel) { Native.isNative(handle) to Native.note(handle) }
        if (native) part.uri = uri
        part.say(if (note.isEmpty() || part.isMesh) tr("Opened {0}", name) else tr("Opened {0}: {1}", name, core(note)))
        select(part)
        if (part.isMesh) problem = tr("{0} can be viewed, rendered and exported, but not edited. {1}", name, core(note))
        if (kept || !lent) remember(uri, name)
    }
    /** The same for a file from Android's picker, after which the parts may still have to be opened again */
    fun insertPicked(uri: Uri, step: Int) = launch { insert(uri, step) }
    /** Puts the bodies of another file into the part in view; with a [step] in place of those that it inserted. */
    fun insert(uri: Uri, step: Int = -1) {
        val part = current ?: return
        if (!part.canEdit || sketch != null || looking) return
        val closing = closeForm()
        part.busy = true
        launch {
            closing?.join()
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            part.say(tr("Reading {0}…", name))
            val beside = DoubleArray(1)
            val error = withTemp { temp ->
                val copied = withContext(Dispatchers.IO) { runCatching { copy(uri, temp) } }
                if (copied.isFailure) copied.exceptionOrNull()?.message ?: "The file cannot be opened."
                else onKernel(part, null) { doc -> ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { Native.offer(doc, it.fd, baseName(name), beside) } }
            }
            part.busy = false
            part.say("")
            if (error != null) { problem = "$name: ${core(error)}"; return@launch }
            if (current !== part || !part.canEdit || sketch != null || looking) { onKernel(part, Unit) { Native.withdraw(it) }; return@launch }
            if (step >= 0) editStep(step, true) else { closeForm()?.join(); open(Form(Kind.Insert, offered = true).apply { values["x"] = Format.number(beside[0]) }) }
        }
    }
    private fun copy(uri: Uri, to: File) {
        val input = try { resolver.openInputStream(uri) } catch (e: Exception) { null }
            ?: throw IOException("The file cannot be opened. It may have been moved or deleted.")
        input.use { from ->
            FileOutputStream(to).use { out ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_FILE) throw IOException("The file is larger than 200 MB.")
                    out.write(buffer, 0, n)
                }
            }
        }
    }

    private suspend fun write(part: Part, uri: Uri, kind: Int, quality: Int = 1): Boolean = withTemp { temp ->
        val sum = make(part, temp, kind, quality)
        sum != 0L && withContext(Dispatchers.IO) { runCatching { deliver(temp, uri, sum) }.getOrDefault(false) }
    }
    /** Writes a file of this [kind] and returns its checksum, or 0. */
    private suspend fun make(part: Part, file: File, kind: Int, quality: Int): Long {
        if (kind != Output.PDF) return onKernel(part, 0L) { writeLocal(it, file, kind, quality) }
        val paper = onKernel(part, null) { Paper.read(it, false) } ?: return 0
        return withContext(Dispatchers.IO) {
            runCatching {
                paper.pdf(file)
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { Native.checksum(it.fd) }
            }.getOrDefault(0L)
        }
    }
    private fun writeLocal(handle: Long, file: File, kind: Int, quality: Int = 1): Long = runCatching {
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        ParcelFileDescriptor.open(file, mode).use { Native.write(handle, it.fd, kind, quality) }
    }.getOrDefault(0L)
    private fun deliver(from: File, uri: Uri, sum: Long): Boolean {
        var regular = false
        (resolver.openFileDescriptor(uri, "wt") ?: return false).use { target ->
            val fd = target.fileDescriptor
            FileInputStream(from).use { it.copyTo(FileOutputStream(fd)) }
            regular = OsConstants.S_ISREG(Os.fstat(fd).st_mode)
            if (regular) { runCatching { Os.ftruncate(fd, from.length()) }; Os.fsync(fd) }
        }
        // Read it back: "Saved" must be true. Cloud storage uploads later, so only for real files.
        return !regular || (resolver.openFileDescriptor(uri, "r") ?: return true).use { Native.checksum(it.fd) } == sum
    }

    /** Saves to the part's own file when there is one; [then] runs only after success. */
    fun save(part: Part, then: () -> Unit = {}) { part.uri?.let { saveTo(part, it, then) } }
    fun saveTo(part: Part, uri: Uri, then: () -> Unit = {}) = launch { saveNow(part, uri, false, then) }
    private suspend fun saveNow(part: Part, uri: Uri, quiet: Boolean, then: () -> Unit) {
        if (!part.canEdit || part !in parts) return
        part.busy = true
        val changes = part.changes
        backup() // a failed write must never cost the only copy
        val drawing = sketch?.part === part
        keepDrawing(part)
        val ok = write(part, uri, if (drawing) Native.BACKUP else Native.TABCAD)
        val whole = onKernel(part, true) { Native.timelineSaved(it) }
        part.busy = false
        if (part !in parts) return
        if (!ok) {
            if (quiet) { part.say(tr("Autosave failed, use Save")); scheduleAutosave(part) } else problem = tr("The file could not be saved. Your part is still open.")
            return
        }
        val name = withContext(Dispatchers.IO) { keepAccess(uri); displayName(uri) }
        part.uri = uri
        part.name = baseName(name)
        part.dirty = part.changes != changes
        part.autosave?.cancel()
        part.autosave = null
        part.say(if (whole) (if (quiet) tr("Saved automatically") else tr("Saved")) else tr("Saved, but the timeline is too large for a file"))
        remember(uri, name)
        scheduleBackup()
        then()
    }

    /** Saves a changed part to its own file after the time from the settings. */
    private fun scheduleAutosave(part: Part) {
        if (settings.autosave == 0 || part.uri == null || !part.dirty || part.autosave != null) return
        part.autosave = launch {
            delay(settings.autosave * 60_000L)
            while (part.busy) delay(1000)
            part.autosave = null // from here on nothing may cancel it
            val uri = part.uri
            if (uri != null && part.dirty) scope.launch { saveNow(part, uri, true) {} }
        }
    }
    fun autosaveChanged() {
        for (part in parts) { part.autosave?.cancel(); part.autosave = null; scheduleAutosave(part) }
    }

    fun export(part: Part, uri: Uri, output: Output, quality: Int) = launch { exportNow(part, uri, output, quality) }
    private suspend fun exportNow(part: Part, uri: Uri, output: Output, quality: Int): Boolean {
        if (part.busy || part !in parts) return false
        part.busy = true
        val ok = write(part, uri, output.kind, quality)
        part.busy = false
        if (ok) part.say(tr("{0} exported", output.title)) else problem = tr("The {0} file could not be written.", output.title)
        return ok
    }
    private fun shareFile(name: String, extension: String): File { // the one of the last time is not needed any more
        val dir = File(context.cacheDir, SHARE_DIR)
        dir.deleteRecursively()
        dir.mkdirs()
        return File(dir, name.map { if (it.isLetterOrDigit() || it in " .-_()") it else '_' }.joinToString("").take(80).trim('.', ' ').ifEmpty { "part" } + extension)
    }
    /** Makes a file for another app; [then] gets it. */
    fun share(part: Part, output: Output, quality: Int, name: String, then: (File) -> Unit) = launch {
        if (part.busy || part !in parts) return@launch
        part.busy = true
        val file = withContext(Dispatchers.IO) { shareFile(name, output.extension) }
        val ok = make(part, file, output.kind, quality) != 0L
        part.busy = false
        if (ok) then(file) else problem = tr("The {0} file could not be written.", output.title)
    }
    suspend fun printCheck(part: Part, quality: Int): PrintCheck? = onKernel(part, null) { h -> Native.printCheck(h, quality).let { PrintCheck(it[0].toInt(), it[1].toInt(), it[2], it.drop(3)) } }

    private fun remember(uri: Uri, name: String) {
        recent.removeAll { it.uri == uri }
        recent.add(0, Recent(uri, name))
        while (recent.size > 8) recent.removeAt(recent.size - 1)
        saveRecent()
    }
    private fun saveRecent() {
        val text = JSONArray(recent.map { JSONObject().put("uri", it.uri.toString()).put("name", it.name) }).toString()
        scope.launch(Dispatchers.IO) { runCatching { replace(recentFile, text) } }
    }

    // ---- automatic backup ----------------------------------------------------------

    private fun replace(file: File, text: String) {
        val next = File(file.path + ".new")
        FileOutputStream(next).use { it.write(text.toByteArray()); it.fd.sync() }
        if (!next.renameTo(file)) throw IOException("rename")
    }

    private fun scheduleBackup() {
        backupJob?.cancel()
        backupJob = launch { delay(2000); scope.launch { backup() } } // once started it is not cancelled
    }
    fun backupNow() { backupJob?.cancel(); launch { backup() } }

    private suspend fun backup() = backupLock.withLock {
        val tabs = JSONArray()
        for (part in parts.toList()) {
            val changes = part.changes
            if (part.backedUp != changes) {
                keepDrawing(part)
                val done = onKernel(part, false) {
                    sessionDir.mkdirs()
                    val next = File(sessionDir, part.id + ".new")
                    writeLocal(it, next, Native.BACKUP) != 0L && next.renameTo(File(sessionDir, part.id))
                }
                if (done) part.backedUp = changes else if (part.backedUp < 0) continue
            }
            tabs.put(JSONObject().put("id", part.id).put("name", part.name).put("uri", part.uri?.toString() ?: "").put("dirty", part.dirty))
        }
        val text = JSONObject().put("tabs", tabs).put("current", current?.id ?: "").toString()
        withContext(Dispatchers.IO) { runCatching { replace(sessionFile, text) } }
        Unit
    }

    /** How many starts in a row died while opening the last parts. */
    private fun unfinishedStarts(): Int {
        if (!startMark.exists()) return 0
        val before = runCatching { startMark.readText().toInt() }.getOrDefault(0)
        val began = startMark.lastModified()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return before + 1 // nobody knows why it ended
        val end = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
        }.getOrNull() ?: return before + 1
        // Closing the app soon after the start is no failure; closing it after a long wait may be one.
        val justClosed = end.timestamp < began || (end.reason in CLOSED && end.timestamp - began < 15_000)
        return if (justClosed) before else before + 1
    }

    private suspend fun restore() {
        val unfinished = withContext(Dispatchers.IO) { unfinishedStarts() }
        trace("unfinished starts $unfinished")
        if (unfinished >= 3) {
            val answer = CompletableDeferred<Boolean>()
            reopen = answer
            val again = answer.await()
            reopen = null
            if (!again) withContext(Dispatchers.IO) {
                asideDir.deleteRecursively()
                sessionDir.renameTo(asideDir)
                sessionFile.delete()
            }
        }
        val session = withContext(Dispatchers.IO) {
            runCatching { startMark.writeText("$unfinished") }
            runCatching {
                val a = JSONArray(recentFile.readText())
                List(a.length()) { a.getJSONObject(it) }.map { Recent(Uri.parse(it.getString("uri")), it.getString("name")) }
            }.getOrNull()?.let { list -> withContext(Dispatchers.Main) { recent += list } }
            runCatching { JSONObject(sessionFile.readText()) }.getOrDefault(JSONObject())
        }
        val tabs = session.optJSONArray("tabs") ?: JSONArray()
        for (i in 0 until tabs.length()) {
            val t = tabs.getJSONObject(i)
            val id = runCatching { UUID.fromString(t.getString("id")).toString() }.getOrNull() ?: continue // never a path
            val handle = withContext(kernel) {
                runCatching {
                    ParcelFileDescriptor.open(File(sessionDir, id), ParcelFileDescriptor.MODE_READ_ONLY).use { Native.open(it.fd, arrayOfNulls(1)) }
                }.getOrDefault(0L)
            }
            if (handle == 0L) { // never delete what could not be read, and say so
                val name = t.optString("name", "Part")
                withContext(Dispatchers.IO) { asideDir.mkdirs(); File(sessionDir, id).renameTo(File(asideDir, id)) }
                trace("not restored $name")
                problem = tr("{0} could not be reopened from the backup.", name)
                continue
            }
            withContext(kernel) { Native.setActive(handle, false) } // only the visible part keeps its triangles
            val part = add(handle, t.optString("name", "Part"), id)
            part.uri = t.optString("uri").takeIf { it.isNotEmpty() }?.let(Uri::parse)
            part.dirty = t.optBoolean("dirty")
            part.backedUp = part.changes
            scheduleAutosave(part)
            trace("restored ${part.name} dirty ${part.dirty}")
        }
        val kept = parts.map { it.id }.toSet()
        withContext(kernel) { sessionDir.listFiles()?.filter { it.name !in kept }?.forEach { it.delete() } }
        val first = parts.firstOrNull { it.id == session.optString("current") } ?: parts.firstOrNull()
        if (first != null) onKernel(first, null) { Native.setActive(it, true) }
        withContext(kernel) { startMark.delete() }
        if (first != null) select(first) else createNow("Untitled", tr("Start with Create Sketch or Box"), Native::newFile)
    }

    private companion object {
        const val MAX_FILE = 200L shl 20
        const val PICTURE_SIZE = 3000 // pixels of the longer side
        @get:RequiresApi(Build.VERSION_CODES.R)
        val CLOSED get() = setOf(
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED,
            ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE, ApplicationExitInfo.REASON_PACKAGE_UPDATED,
        )
        fun baseName(name: String): String {
            val ext = READABLE.firstOrNull { name.endsWith(it, ignoreCase = true) } ?: return name
            return name.dropLast(ext.length).ifEmpty { name }
        }
    }
}

/** Largest possible values. They are kept in full: 1.999999, not 2 and not 1.9. */
object Limit {
    const val STEP = 1e-6
    fun below(v: Double): Double = java.math.BigDecimal(v + STEP / 1000).setScale(6, java.math.RoundingMode.FLOOR).toDouble()
    fun text(v: Double): String = java.math.BigDecimal(v).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    /** For reading: 1.999999 is shown as 1.99… */
    fun shown(v: Double): String = text(v).let { if (it.endsWith("9999")) it.trimEnd('9').let { start -> if (start.endsWith(".")) start + "99…" else start + "9…" } else Format.number(v) }
}
object Format {
    fun number(v: Double): String = java.math.BigDecimal(v).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}
