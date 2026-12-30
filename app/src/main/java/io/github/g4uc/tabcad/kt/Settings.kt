package io.github.g4uc.tabcad.kt

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** The size of the interface that the user chose, 0 = as the screen needs it. Everything that has a size reads it. */
var interfaceScale by mutableStateOf(0f)
    private set

/** How the pen is used, which the settings change as a whole */
data class InputChoice(val penMode: Boolean, val leftHanded: Boolean, val menu: List<Command>, val sketchMenu: List<Command>)

/** What the user chose; every change is stored at once. */
class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun <T> saved(first: T, write: SharedPreferences.Editor.(T) -> Unit) = object : ReadWriteProperty<Any?, T> {
        private var state by mutableStateOf(first)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { state = value; store.edit().apply { write(value) }.apply() }
    }

    private var storedLook by saved(Look(store.getString("theme", "") ?: "", readAccent("accent"), readColor("ownAccent"), readColor("iconColor")?.let { if (it == 0x128A34) Accent.Green.view else it } ?: Accent.Blue.view,
        store.getBoolean("contrast", false), Strong.read(store.getString("strongLight", null)), Strong.read(store.getString("strongDark", null)), store.getBoolean("endlessGrid", true), store.getFloat("scale", 0f), store.getBoolean("tree", false), store.getBoolean("fullScreen", false))) {
        putString("theme", it.theme); putString("accent", it.accent.name); putString("ownAccent", it.ownAccent?.let { c -> "%06X".format(c) }); putString("iconColor", "%06X".format(it.icon)); putBoolean("contrast", it.contrast); putString("strongLight", it.strongLight.text()); putString("strongDark", it.strongDark.text())
        putBoolean("endlessGrid", it.endlessGrid); putFloat("scale", it.scale); putBoolean("tree", it.tree); putBoolean("fullScreen", it.fullScreen)
    }
    var look: Look
        get() = storedLook
        set(value) {
            storedLook = value
            interfaceScale = value.scale
            treeStyle = value.tree
        }
    init { interfaceScale = look.scale; treeStyle = look.tree }
    /** The pane of the layout with the tree: its width in dp, and whether it is folded */
    fun keepPane(wide: Int, folded: Boolean) {
        paneWide = wide
        paneFolded = folded
        paneCalled = false
        store.edit().putInt("paneWide", wide).putBoolean("paneFolded", folded).apply()
        trace("pane $wide folded $folded")
    }
    init { paneWide = store.getInt("paneWide", PANE); paneFolded = store.getBoolean("paneFolded", false) }
    /** The code of a language, or empty for the one of the device */
    var language by saved(store.getString("language", null).orEmpty()) { putString("language", it); Texts.use(it) }
    init { Texts.use(language, context) }
    /** Minutes from the first unsaved change until the part is saved to its file, 0 = never. */
    var autosave by saved(store.getInt("autosave", 0)) { putInt("autosave", it) }
    /** Whether the instructions of the first start were seen or skipped */
    var introduced by saved(store.getBoolean("introduced", false)) { putBoolean("introduced", it) }
    /** The version whose news were shown, or that was installed first; null: one before 6.1 */
    var newsOf by saved(store.getString("news", null)) { putString("news", it) }
    /** Off: there is no pen, so its button must not be needed for anything. */
    var penMode by saved(store.getBoolean("penMode", hasPen())) { putBoolean("penMode", it) }
    /** The pen that was used last, null = none yet */
    var pen by saved(Pen.read(store.getString("pen", null))) { putString("pen", it?.text) }; private set
    private var penDevice = -1
    private var penMaker = ""
    /** Every event of a pen comes here, so that the app knows what this one can do. */
    fun penUsed(e: MotionEvent, index: Int) {
        if (e.deviceId != penDevice) { penDevice = e.deviceId; penMaker = Pen.makerOf(e.device) }
        val known = pen?.takeIf { it.maker == penMaker }
        val now = (known ?: Pen(penMaker)).after(e, index)
        if (now === known) return
        pen = now
        trace("pen is ${now.about}")
        if (!penMode && !store.contains("penMode")) penMode = true // nobody has chosen yet, and there is a pen
    }
    fun penHasButton() { pen?.takeIf { !it.button }?.let { pen = it.copy(button = true) } }
    /** Without a button on the pen the menu needs one on the screen. */
    val menuButton get() = !penMode || pen?.hasButton != true && !Build.MANUFACTURER.equals("samsung", true)
    /** Which hand has the pen: a finger of the other one is held on the screen to select several. */
    var leftHanded by saved(store.getBoolean("leftHanded", false)) { putBoolean("leftHanded", it) }
    /** How far the window of a command was moved from its place at the right, in dp */
    var windowX by saved(store.getFloat("windowX", 0f)) { putFloat("windowX", it) }
    var windowY by saved(store.getFloat("windowY", 0f)) { putFloat("windowY", it) }
    /** Commands of the marking menu, clockwise from the top. */
    var menu by saved(readMenu(store.getString("menu", null), DEFAULT_MENU)) { list -> putString("menu", list.joinToString(",") { it.name }) }

    /** The same for an open sketch */
    var sketchMenu by saved(readMenu(store.getString("sketchMenu", null), DEFAULT_SKETCH_MENU)) { list -> putString("sketchMenu", list.joinToString(",") { it.name }) }

    var input: InputChoice
        get() = InputChoice(penMode, leftHanded, menu, sketchMenu)
        set(value) {
            if (value.penMode != penMode) penMode = value.penMode // else the first pen may still switch it on
            leftHanded = value.leftHanded
            menu = value.menu
            sketchMenu = value.sketchMenu
        }

    /** Lines of a title block that the next drawing begins with: who draws for whom, and which fields it shows */
    var titleBlock by saved(store.getString("titleBlock", null).orEmpty()) { putString("titleBlock", it) }

    /** The last choices in 3D Print */
    var print by saved(PrintSetup.read(store.getString("print", null))) { putString("print", it.toString()) }
    /** Colours of the Render mode that the user mixed, the newest first */
    var colors by saved(store.getString("colors", null).orEmpty().split(',').mapNotNull { it.toIntOrNull(16) }.take(OWN_COLORS)) { list -> putString("colors", list.joinToString(",") { "%06x".format(it) }) }

    /** Pixels in a millimetre that the user measured, for every screen of the device */
    private var measured by saved(store.getString("glass", null).orEmpty().split(',').mapNotNull { s -> s.substringAfter('=', "").toFloatOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { s.substringBefore('=') to it } }.toMap()) { all -> putString("glass", all.entries.joinToString(",") { "${it.key}=${it.value}" }) }
    fun isMeasured(glass: Glass) = glass.name in measured
    fun pxPerMm(glass: Glass) = measured[glass.name] ?: glass.pxPerMm
    /** null = as Android says */
    fun measure(glass: Glass, pxPerMm: Float?) { measured = if (pxPerMm == null) measured - glass.name else measured + (glass.name to pxPerMm.coerceIn(glass.pxPerMm / 2, glass.pxPerMm * 2)) }

    /** What stands in the toolbar, for every section of it. Each layout keeps its own, also for the modes that both have. */
    var tools by saved(Tools.read(false) { store.getString("tools${it.name}", null) }) { keep("tools", it) }
    var treeTools by saved(Tools.read(true) { store.getString("treeTools${it.name}", null) }) { keep("treeTools", it) }
    /** Of the layout that is shown */
    val shownTools get() = if (treeStyle) treeTools else tools
    private fun SharedPreferences.Editor.keep(key: String, all: Map<ToolGroup, Tools>) { for ((section, t) in all) if (t == section.first) remove(key + section.name) else putString(key + section.name, t.text()) }

    private fun readColor(key: String) = store.getString(key, null)?.toIntOrNull(16)
    private fun readAccent(key: String) = store.getString(key, null).let { name -> Accent.entries.firstOrNull { it.name == name } ?: Accent.Blue }
    private fun readMenu(text: String?, first: List<Command>): List<Command> {
        val names = text?.split(',') ?: return first
        return List(DEFAULT_MENU.size) { i -> Command.entries.firstOrNull { it.name == names.getOrNull(i) } ?: Command.None }
    }
    private fun hasPen() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.supportsSource(InputDevice.SOURCE_STYLUS) == true }

    companion object {
        const val OWN_COLORS = 6
        val DEFAULT_MENU = listOf(Command.Sketch, Command.Extrude, Command.Fit, Command.Fillet, Command.Undo, Command.Redo, Command.Clear, Command.Shell)
        val DEFAULT_SKETCH_MENU = listOf(Command.Line, Command.Rectangle, Command.Dimension, Command.Circle, Command.Undo, Command.Trim, Command.Select, Command.Finish)
        val AUTOSAVE_MINUTES = listOf(0, 1, 2, 5, 10, 30)
    }
}
