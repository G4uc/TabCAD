package io.github.g4uc.tabcad.kt

import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The second layout: a pane at the left holds the steps as a tree and the window of a command, the tabs of the toolbar are below it,
 * and commands have the names that users of such programs know. Only what is shown changes, never the part or its file.
 */
var treeStyle by mutableStateOf(false)
    internal set

private const val PANE = 286 // dp, as wide as the window of a command
/** The width of the pane in dp, which the 3D view leaves free; 0 where it would take too much of the screen. */
fun paneWidth(resources: Resources): Int =
    if (treeStyle && resources.configuration.screenWidthDp * resources.displayMetrics.density / resources.scaledDensity() >= 840) PANE else 0

internal val TREE_COMMANDS = mapOf(
    Command.Extrude to "Extruded Boss/Base", Command.Revolve to "Revolved Boss/Base", Command.Sweep to "Swept Boss/Base", Command.Loft to "Lofted Boss/Base",
    Command.RectangularPattern to "Linear Pattern", Command.SplitBody to "Split", Command.OffsetPlane to "Plane", Command.AxisAlong to "Axis",
    Command.InsertPart to "Insert Components", Command.Parameters to "Equations", Command.Section to "Section View", Command.Interference to "Interference Detection", Command.PartsList to "Bill of Materials",
    Command.Dimension to "Smart Dimension", Command.Project to "Convert Entities", Command.Trim to "Trim Entities", Command.Offset to "Offset Entities", Command.Mirror to "Mirror Entities",
    Command.Corner to "Sketch Fillet", Command.Slot to "Straight Slot", Command.Finish to "Exit Sketch", Command.LookAt to "Normal To", Command.Sketch to "Sketch", Command.Fit to "Zoom to Fit")
/** Where there is little room */
internal val TREE_BRIEF = mapOf(Command.Extrude to "Boss-Extrude", Command.Revolve to "Revolve", Command.Sweep to "Sweep", Command.Loft to "Loft", Command.Dimension to "Smart Dim.")
internal val TREE_KINDS = mapOf(Kind.Extrude to "Boss-Extrude", Kind.Rectangular to "LPattern", Kind.Circular to "CirPattern", Kind.Split to "Split", Kind.OffsetPlane to "Plane", Kind.AnglePlane to "Plane", Kind.Midplane to "Plane",
    Kind.TangentPlane to "Plane", Kind.Axis to "Axis", Kind.CrossAxis to "Axis", Kind.NormalAxis to "Axis", Kind.Insert to "Insert Component", Kind.Move to "Body-Move/Copy")

/** Boss-Extrude1, Cut-Extrude1, Sketch1: every kind is counted for itself. What somebody named keeps its name, and parts are counted by theirs: Bolt<1>. */
fun treeNames(steps: List<StepInfo>): List<String> {
    val count = HashMap<String, Int>()
    return steps.map { s ->
        val kind = Kind.of(s.kind) ?: return@map s.label
        if (kind == Kind.Insert) return@map s.label + "<${count.merge("<" + s.label, 1, Int::plus)}>"
        val name = if (s.cuts && kind in Kind.Extrude..Kind.Loft) "Cut-" + kind.title.removePrefix("Boss-") else kind.title
        val number = count.merge(name, 1, Int::plus) // also when it is not shown, so that a new name never changes those of the others
        if (s.named) s.label else name + number
    }
}
/** A line of the tree. [below] another one stands a sketch that it is made of, and [sketches] tells that there are such ones. */
class TreeRow(val step: Int, val below: Boolean, val sketches: Boolean)
/** A sketch is only shown below its step when that is [open], or when something is wrong with the sketch or it is [edited]. */
fun treeRows(steps: List<StepInfo>, now: Int, open: Set<Int>, edited: Int): List<TreeRow> {
    fun over(i: Int) = steps[i].user.takeIf { it in (i + 1)..now && steps[it].user < 0 } ?: -1 // not a step that is not built yet, or that stands below another one
    val under = steps.indices.filter { over(it) >= 0 }.groupBy { over(it) }
    val rows = ArrayList<TreeRow>()
    for (i in steps.indices) if (steps[i].kind != "new" && over(i) < 0) {
        rows += TreeRow(i, false, i in under)
        for (k in under[i].orEmpty()) if (i in open || k == edited || steps[k].error.isNotEmpty()) rows += TreeRow(k, true, false)
    }
    return rows
}
/** Extrude is on another tab there. */
fun treeHint(text: String) = if (treeStyle) text.replace("Tap Extrude to pull", "Open Features to extrude").replace("tap Extrude to pull", "open Features to extrude") else text
/** The names of its sizes and planes */
fun treeLabel(field: Field) = if (!treeStyle) field.label else when { field.label == "Taper Angle" -> "Draft"; field !in Kind.Extrude.fields -> field.label; field.key == "distance" -> "Depth"; field.key == "distance2" -> "Depth 2"; else -> treeWord(field.label) }
fun treePlane(id: String, name: String) = if (!treeStyle) name else when (id) { "p:XY" -> "Top"; "p:XZ" -> "Front"; "p:YZ" -> "Right"; else -> name }
/** What the choices of a command are called there */
fun treeWord(text: String) = if (!treeStyle) text else when (text) { "Extent" -> "End Cond."; "Profile" -> "Contours"; "Distance" -> "Blind"; "All" -> "Through All"; "Symmetric" -> "Mid Plane"; else -> text }
