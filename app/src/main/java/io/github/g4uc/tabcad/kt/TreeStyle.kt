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

const val PANE = 298 // dp, as wide as the window of a command with the edge that is dragged
const val STRIP = 36 // dp, what stays of the folded pane, so that there is always something to open it with
private const val LEAST = 200 // dp, the narrowest tree
private const val FOLDS = 130 // dp, an edge that is dragged further to the left folds the pane

/** What the user made of the pane; Settings keep it. */
var paneWide by mutableStateOf(PANE)
    internal set
var paneFolded by mutableStateOf(false)
    internal set
/** The window of a command is in the pane. It needs the usual width, and opens a folded pane until it is done or folded again. */
var paneBusy by mutableStateOf(false)
var paneCalled by mutableStateOf(false)
val paneOpen get() = !paneFolded || paneCalled

private fun widthOf(resources: Resources) = resources.configuration.screenWidthDp * resources.displayMetrics.density / resources.scaledDensity()
/** A width that the pane can have on this screen: whatever is stored, more than half of the screen stays for the part. */
private fun allowed(wide: Int, resources: Resources) = wide.coerceIn(if (paneBusy) PANE else LEAST, maxOf(PANE, (widthOf(resources) * 0.45f).toInt()))
/** The width of the pane in dp, which the 3D view leaves free; 0 where it would take too much of the screen. */
fun paneWidth(resources: Resources): Int = if (!treeStyle || widthOf(resources) < 840) 0 else if (paneOpen) allowed(paneWide, resources) else STRIP
/** The width for an edge that is dropped at [x], or null when that folds the pane. */
fun paneDropped(x: Float, resources: Resources): Int? = if (x < FOLDS) null else allowed(x.toInt(), resources)

internal val TREE_COMMANDS = mapOf(
    Command.Extrude to "Extruded Boss/Base", Command.Revolve to "Revolved Boss/Base", Command.Sweep to "Swept Boss/Base", Command.Loft to "Lofted Boss/Base",
    Command.Hole to "Hole Wizard", Command.RectangularPattern to "Linear Pattern", Command.SplitBody to "Split", Command.OffsetPlane to "Plane", Command.AxisAlong to "Axis",
    Command.InsertPart to "Insert Components", Command.Parameters to "Equations", Command.Section to "Section View", Command.Interference to "Interference Detection", Command.PartsList to "Bill of Materials",
    Command.Dimension to "Smart Dimension", Command.Project to "Convert Entities", Command.Trim to "Trim Entities", Command.Offset to "Offset Entities", Command.Mirror to "Mirror Entities",
    Command.Corner to "Sketch Fillet", Command.Slot to "Straight Slot", Command.Finish to "Exit Sketch", Command.LookAt to "Normal To", Command.Sketch to "Sketch", Command.Fit to "Zoom to Fit",
    Command.Move to "Move/Copy Bodies", Command.Midplane to "Mid Plane", Command.NewComponent to "New Part", Command.Joint to "Mate", Command.AsBuiltJoint to "As-Built Mate", Command.JointOrigin to "Mate Reference",
    Command.Ground to "Fix", Command.RigidGroup to "Lock Mate", Command.DriveJoints to "Mate Controller", Command.ContactSet to "Contact")
/** Where there is little room */
internal val TREE_BRIEF = mapOf(Command.Extrude to "Boss-Extrude", Command.Revolve to "Revolve", Command.Sweep to "Sweep", Command.Loft to "Loft", Command.Dimension to "Smart Dim.",
    Command.Move to "Move/Copy", Command.JointOrigin to "Mate Ref.", Command.DriveJoints to "Mate Control")
internal val TREE_KINDS = mapOf(Kind.Extrude to "Boss-Extrude", Kind.Hole to "Hole Wizard", Kind.Rectangular to "LPattern", Kind.Circular to "CirPattern", Kind.Split to "Split", Kind.OffsetPlane to "Plane", Kind.AnglePlane to "Plane", Kind.Midplane to "Plane",
    Kind.LinesPlane to "Plane", Kind.TangentPlane to "Plane", Kind.Axis to "Axis", Kind.CrossAxis to "Axis", Kind.NormalAxis to "Axis", Kind.Insert to "Insert Component", Kind.Move to "Body-Move/Copy",
    Kind.Joint to "Mate", Kind.AsBuilt to "As-Built Mate", Kind.JointOrigin to "Mate Reference", Kind.Ground to "Fix", Kind.RigidGroup to "Lock Mate", Kind.Contact to "Contact", Kind.Canvas to "Sketch Picture")

/** Boss-Extrude1, Cut-Extrude1, Sketch1: every kind is counted for itself. What somebody named keeps its name, and parts are counted by theirs: Bolt<1>. */
fun treeNames(steps: List<StepInfo>): List<String> {
    val count = HashMap<String, Int>()
    val names = steps.map { it.label }.toTypedArray()
    for (i in steps.indices.sortedBy { steps[it].id }) { // in the order in which they were made, so that a step keeps its number when it is moved
        val s = steps[i]
        val kind = Kind.of(s.kind) ?: continue
        if (kind == Kind.Insert) { names[i] = s.label + "<${count.merge("<" + s.label, 1, Int::plus)}>"; continue }
        val name = tr(if (s.cuts && kind in Kind.Extrude..Kind.Loft) "Cut-" + kind.plain.removePrefix("Boss-") else kind.plain)
        val number = count.merge(name, 1, Int::plus) // also when it is not shown, so that a new name never changes those of the others
        if (!s.named) names[i] = name + number
    }
    return names.asList()
}
/** A line of the tree. [below] another one stands a sketch that it is made of, and [sketches] tells that there are such ones. */
class TreeRow(val step: Int, val below: Boolean, val sketches: Boolean, /** Its heading; [step] is the first one in it then. */ val folder: StepFolder? = null, val inside: Boolean = false)
/** A sketch is only shown below its step when that is [open], or when something is wrong with the sketch or it is [edited]. */
fun treeRows(steps: List<StepInfo>, now: Int, open: Set<Int>, edited: Int, folders: List<StepFolder> = emptyList(), shut: Set<String> = emptySet()): List<TreeRow> {
    fun over(i: Int) = steps[i].user.takeIf { it in (i + 1)..now && steps[it].user < 0 } ?: -1 // not a step that is not built yet, or that stands below another one
    val under = steps.indices.filter { over(it) >= 0 }.groupBy { over(it) }
    val rows = ArrayList<TreeRow>()
    for (i in steps.indices) {
        val folder = folders.firstOrNull { i in it.first..it.last }
        if (folder?.first == i) rows += TreeRow(i, false, false, folder)
        if (steps[i].kind == "new" || over(i) >= 0 || folder != null && folder.id in shut) continue
        rows += TreeRow(i, false, i in under, inside = folder != null)
        for (k in under[i].orEmpty()) if (i in open || k == edited || steps[k].error.isNotEmpty()) rows += TreeRow(k, true, false, inside = folder != null)
    }
    return rows
}
/** Extrude is on another tab there. */
fun treeHint(text: String) = if (treeStyle && Texts.english) text.replace("Tap Extrude to pull", "Open Features to extrude").replace("tap Extrude to pull", "open Features to extrude") else core(text)
/** The names of its sizes and planes */
fun treeLabel(field: Field) = tr(if (!treeStyle) field.label else when { field.label == "Taper Angle" -> "Draft"; field in Kind.Rectangular.fields || field in Kind.Circular.fields -> field.label.replace("Quantity", "Instances"); field !in Kind.Extrude.fields -> field.label; field.key == "distance" -> "Depth"; field.key == "distance2" -> "Depth 2"; else -> wordOf(field, field.label) })
fun treePlane(id: String, name: String) = if (!treeStyle) name else when (id) { "p:XY" -> tr("Top§plane"); "p:XZ" -> tr("Front§plane"); "p:YZ" -> tr("Right§plane"); else -> name }
/** What the choices of a command are called there */
fun treeWord(field: Field, text: String) = tr(wordOf(field, text))
private fun wordOf(field: Field, text: String) = if (!treeStyle) text else when (field) {
    in Kind.Combine.fields -> when (text) { "Join" -> "Add"; "Cut" -> "Subtract"; "Intersect" -> "Common"; else -> text }
    in Kind.Joint.fields, in Kind.AsBuilt.fields -> when (text) { "Rigid" -> "Lock"; "Revolute" -> "Hinge"; "Cylindrical" -> "Concentric"; "Pin-Slot" -> "Slot"; "Planar" -> "Coincident"; else -> text }
    in Kind.Hole.fields -> when (text) { "Extent" -> "End Cond."; "All" -> "Through All"; "Depth" -> "Blind"; else -> text }
    in Kind.Extrude.fields, in Kind.Revolve.fields, in Kind.Sweep.fields, in Kind.Loft.fields -> when (text) { "Extent" -> "End Cond."; "Distance" -> "Blind"; "All" -> "Through All"; "To Object" -> "Up To Surface"; "Wall" -> "Thin Feature"; "Centered" -> "Mid-Plane"; "Symmetric" -> "Mid Plane"; "Join" -> "Merge Result"; else -> text }
    else -> text
}
/** What is selected for a command */
fun treeRole(kind: Kind, role: Role) = tr(if (!treeStyle) role.label else when (kind to role.key) {
    Kind.Extrude to "profile", Kind.Revolve to "profile" -> "Contours"
    Kind.Extrude to "until" -> "Face/Plane"
    Kind.Hole to "at" -> "Positions"
    Kind.Revolve to "axis" -> "Axis of Rev."
    Kind.Loft to "profile" -> "Profiles"
    Kind.Shell to "face" -> "Remove"
    Kind.Mirror to "plane" -> "Mirror Plane"
    Kind.Combine to "target" -> "Main Body"
    Kind.Split to "plane" -> "Trim Tool"
    Kind.OffsetPlane to "plane", Kind.Midplane to "plane", Kind.AnglePlane to "axis", Kind.LinesPlane to "axis" -> "Reference 1"
    Kind.Midplane to "plane2", Kind.AnglePlane to "plane", Kind.LinesPlane to "axis2" -> "Reference 2"
    else -> role.label
})
/** The ways to draw a shape */
fun treeWay(shape: String, way: String) = tr(if (!treeStyle) way else when ("$shape $way") {
    "Rectangle 2 Points" -> "Corner"; "Rectangle 3 Points" -> "3 Point"; "Arc Center" -> "Centerpoint"; "Arc 3 Points" -> "3 Point"
    "Polygon To corner" -> "Circumscribed"; "Polygon To side" -> "Inscribed"; else -> way
})
/** Joints are mates there. Not for names that somebody gave. The other languages have sentences of their own for it. */
fun treeNote(text: String) = if (!treeStyle || !Texts.english) text else text.replace("Joint", "Mate").replace("joint", "mate").replace("grounded", "fixed")
