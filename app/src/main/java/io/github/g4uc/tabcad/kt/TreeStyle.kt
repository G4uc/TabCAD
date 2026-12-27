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

/** Boss-Extrude1, Cut-Extrude1, Sketch1: every kind is counted for itself. */
fun treeNames(steps: List<StepInfo>): List<String> {
    val count = HashMap<String, Int>()
    return steps.map { s ->
        val kind = Kind.of(s.kind) ?: return@map s.label
        val name = if (s.cuts && kind in Kind.Extrude..Kind.Loft) "Cut-" + kind.title.removePrefix("Boss-") else kind.title
        name + count.merge(name, 1, Int::plus)
    }
}
/** What the choices of a command are called there */
fun treeWord(text: String) = if (!treeStyle) text else when (text) { "Extent" -> "End Cond."; "Distance" -> "Blind"; "All" -> "Through All"; "Symmetric" -> "Mid Plane"; else -> text }
