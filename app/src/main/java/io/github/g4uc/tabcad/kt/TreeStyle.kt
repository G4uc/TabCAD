package io.github.g4uc.tabcad.kt

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The second layout: the steps stand in a tree at the left instead of the timeline, the window of a command is there as well,
 * and commands have the names that users of such programs know. Only what is shown changes, never the part or its file.
 */
var treeStyle by mutableStateOf(false)
    internal set

internal val TREE_COMMANDS = mapOf(
    Command.Extrude to "Extruded Boss", Command.Revolve to "Revolved Boss", Command.Sweep to "Swept Boss", Command.Loft to "Lofted Boss",
    Command.RectangularPattern to "Linear Pattern", Command.SplitBody to "Split", Command.OffsetPlane to "Reference Plane", Command.AxisAlong to "Reference Axis",
    Command.InsertPart to "Insert Component", Command.Parameters to "Equations", Command.Section to "Section View", Command.Interference to "Interference Detection", Command.PartsList to "Bill of Materials",
    Command.Dimension to "Smart Dimension", Command.Project to "Convert Entities", Command.Trim to "Trim Entities", Command.Offset to "Offset Entities", Command.Mirror to "Mirror Entities",
    Command.Corner to "Sketch Fillet", Command.Finish to "Exit Sketch", Command.LookAt to "Normal To")
internal val TREE_BRIEF = mapOf(
    Command.Extrude to "Boss", Command.Cut to "Cut", Command.Revolve to "Revolve", Command.Sweep to "Sweep", Command.Loft to "Loft", Command.RectangularPattern to "Linear", Command.OffsetPlane to "Plane", Command.AxisAlong to "Axis",
    Command.InsertPart to "Insert", Command.Section to "Section", Command.Interference to "Interfere", Command.PartsList to "BOM", Command.Dimension to "Smart Dim.", Command.Project to "Convert", Command.Trim to "Trim",
    Command.Offset to "Offset", Command.Mirror to "Mirror", Command.Corner to "Fillet")
internal val TREE_KINDS = mapOf(Kind.Extrude to "Boss-Extrude", Kind.Rectangular to "Linear Pattern", Kind.Split to "Split", Kind.OffsetPlane to "Reference Plane", Kind.Axis to "Reference Axis", Kind.Insert to "Insert Component")
internal val TREE_GROUPS = mapOf(ToolGroup.Create to "FEATURES", ToolGroup.Construct to "REFERENCE", ToolGroup.Inspect to "EVALUATE", ToolGroup.AssembleInspect to "EVALUATE", ToolGroup.Assemble to "COMPONENTS",
    ToolGroup.SketchSolid to "FEATURES", ToolGroup.SketchConstraints to "RELATIONS")

/** Extruded Cut is a tool of its own there, always beside Extruded Boss. */
fun List<Command>.withCut(): List<Command> = if (!treeStyle || Command.Extrude !in this) this else flatMap { if (it == Command.Extrude) listOf(it, Command.Cut) else listOf(it) }
