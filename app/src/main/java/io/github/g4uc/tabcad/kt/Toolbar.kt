package io.github.g4uc.tabcad.kt

import java.text.Collator
import java.util.Locale

/** What the toolbar is for: a mode, or a tab of the layout with the tree. [tree] says which layout has it, null = both of them. */
enum class ToolTab(private val usual: String, val tree: Boolean? = null) {
    Solid("Design", false), Sketch("Sketch", false), Assemble("Assemble", false),
    TreeFeatures("Features", true), TreeSketch("Sketch", true), TreeEvaluate("Evaluate", true), TreeAssembly("Assembly", true),
    Render("Render"), Printing("3D Print"), Drawing("Drawing"), Picture("Picture"),
    /** The small bar at the edge of the view, in every mode that has a view */
    View("View bar");

    val title get() = tr(usual)

    companion object {
        fun of(tree: Boolean) = entries.filter { it.tree == null || it.tree == tree }
        /** The one that is on the screen, or would be */
        fun now(work: Workspace, tree: Boolean): ToolTab = when {
            work.sheet != null -> Drawing
            work.picture != null -> Picture
            work.studio != null -> Render
            work.print != null -> Printing
            work.scene.sketch != null -> if (tree) TreeSketch else Sketch
            tree -> TreeFeatures
            else -> if (work.assembling) Assemble else Solid
        }
    }
}

/** A section of the toolbar: what it holds, and the [shown] ones of it, as long as the user has not changed that. */
enum class ToolGroup(private val usual: String, val tab: ToolTab, val commands: List<Command>, val shown: Set<Command>) {
    Create("CREATE", ToolTab.Solid,
        listOf(Command.Sketch, Command.Extrude, Command.Revolve, Command.Sweep, Command.Loft, Command.Hole, Command.Thread, Command.RectangularPattern, Command.CircularPattern, Command.MirrorBody, Command.Rib, Command.Box, Command.ImportSvg),
        setOf(Command.Sketch, Command.Extrude, Command.Revolve, Command.Sweep, Command.Hole, Command.Thread, Command.RectangularPattern)),
    Modify("MODIFY", ToolTab.Solid,
        listOf(Command.Fillet, Command.Chamfer, Command.Shell, Command.Move, Command.Combine, Command.SplitBody, Command.Draft, Command.Parameters, Command.Configurations),
        setOf(Command.Fillet, Command.Chamfer, Command.Shell, Command.Move, Command.Combine, Command.Parameters)),
    Construct("CONSTRUCT", ToolTab.Solid,
        listOf(Command.OffsetPlane, Command.AnglePlane, Command.Midplane, Command.LinesPlane, Command.TangentPlane, Command.AxisAlong, Command.CrossAxis, Command.NormalAxis),
        setOf(Command.OffsetPlane)),
    Assemble("PARTS", ToolTab.Assemble, listOf(Command.InsertPart, Command.NewComponent, Command.Align, Command.Ground, Command.RigidGroup, Command.Move), setOf(Command.InsertPart, Command.NewComponent, Command.Align, Command.Ground, Command.RigidGroup)),
    Joints("JOINTS", ToolTab.Assemble, listOf(Command.Joint, Command.AsBuiltJoint, Command.JointOrigin), setOf(Command.Joint, Command.AsBuiltJoint, Command.JointOrigin)),
    Motion("MOTION", ToolTab.Assemble, listOf(Command.DriveJoints, Command.MotionLink, Command.ContactSet), setOf(Command.DriveJoints, Command.MotionLink, Command.ContactSet)),
    AssembleInspect("INSPECT", ToolTab.Assemble, listOf(Command.Interference, Command.PartsList, Command.ExplodedView, Command.Measure, Command.Section, Command.RealSize), setOf(Command.Interference, Command.PartsList, Command.ExplodedView, Command.Measure, Command.Section, Command.RealSize)),
    Inspect("INSPECT", ToolTab.Solid, listOf(Command.Measure, Command.Section, Command.RealSize, Command.MassProperties), setOf(Command.Measure, Command.Section, Command.RealSize)),

    SketchSelect("SELECT", ToolTab.Sketch, listOf(Command.Select, Command.Dimension), setOf(Command.Select, Command.Dimension)),
    SketchSolid("SOLID", ToolTab.Sketch, listOf(Command.Extrude, Command.Revolve, Command.Sweep, Command.Loft), setOf(Command.Extrude, Command.Revolve)),
    SketchCreate("CREATE", ToolTab.Sketch,
        listOf(Command.Freehand, Command.Line, Command.Rectangle, Command.Circle, Command.Arc, Command.Polygon, Command.Ellipse, Command.Spline, Command.Text, Command.Project, Command.ImportSvg, Command.Slot, Command.Point, Command.Construction),
        setOf(Command.Freehand, Command.Line, Command.Rectangle, Command.Circle, Command.Arc, Command.Polygon, Command.Ellipse, Command.Spline, Command.Text, Command.Project)),
    SketchModify("MODIFY", ToolTab.Sketch, listOf(Command.Offset, Command.Trim, Command.Corner, Command.Mirror, Command.Delete), setOf(Command.Trim, Command.Corner, Command.Offset, Command.Mirror, Command.Delete)),
    SketchConstraints("CONSTRAINTS", ToolTab.Sketch, Command.entries.filter { it.rule >= 0 }, Command.entries.filter { it.rule >= 0 }.toSet()),

    // The layout with the tree: large tools and stacks of small ones
    TreeBoss("BOSS", ToolTab.TreeFeatures, listOf(Command.Extrude, Command.Revolve, Command.Sweep, Command.Loft, Command.Box)),
    TreeCut("CUT", ToolTab.TreeFeatures, listOf(Command.Cut, Command.Hole, Command.Thread)),
    TreeModify("FEATURES", ToolTab.TreeFeatures, listOf(Command.Fillet, Command.RectangularPattern, Command.Chamfer, Command.Shell, Command.CircularPattern, Command.MirrorBody, Command.Combine, Command.SplitBody, Command.Draft, Command.Rib)),
    /** Its menu is a large tool with this name. */
    TreeReference("REFERENCE GEOMETRY", ToolTab.TreeFeatures, listOf(Command.OffsetPlane, Command.AnglePlane, Command.Midplane, Command.LinesPlane, Command.TangentPlane, Command.AxisAlong, Command.CrossAxis, Command.NormalAxis), emptySet()),
    TreeBodies("BODIES", ToolTab.TreeFeatures, listOf(Command.Move, Command.ImportSvg, Command.Parameters, Command.Configurations), setOf(Command.Move, Command.ImportSvg, Command.Parameters)),
    TreeDimension("DIMENSION", ToolTab.TreeSketch, listOf(Command.Dimension)),
    TreeEntities("ENTITIES", ToolTab.TreeSketch, listOf(Command.Line, Command.Rectangle, Command.Slot, Command.Circle, Command.Arc, Command.Polygon, Command.Spline, Command.Ellipse, Command.Text, Command.Corner, Command.Point, Command.Freehand)),
    TreeEdit("EDIT", ToolTab.TreeSketch, listOf(Command.Trim, Command.Offset, Command.Project, Command.Mirror, Command.Construction)),
    TreeRelations("RELATIONS", ToolTab.TreeSketch, Command.entries.filter { it.rule >= 0 }),
    TreeSelect("SELECT", ToolTab.TreeSketch, listOf(Command.Select, Command.Delete, Command.LookAt)),
    TreeInspect("INSPECT", ToolTab.TreeEvaluate, listOf(Command.Measure, Command.MassProperties, Command.Section, Command.Interference, Command.RealSize)),
    TreeOutput("OUTPUT", ToolTab.TreeEvaluate, listOf(Command.Render, Command.Drawing, Command.Picture, Command.Print, Command.Export)),
    TreeMates("MATES", ToolTab.TreeAssembly, listOf(Command.InsertPart, Command.Joint, Command.AsBuiltJoint, Command.JointOrigin, Command.Align)),
    TreeParts("PARTS", ToolTab.TreeAssembly, listOf(Command.NewComponent, Command.Move, Command.Ground, Command.RigidGroup)),
    TreeMotion("MOTION", ToolTab.TreeAssembly, listOf(Command.DriveJoints, Command.MotionLink, Command.ContactSet)),
    TreeCheck("INSPECT", ToolTab.TreeAssembly, listOf(Command.ExplodedView, Command.PartsList, Command.Interference)),

    // The modes that both layouts have; each layout keeps its own order of them
    Materials("MATERIAL", ToolTab.Render, Command.MATERIALS),
    Backdrops("BACKGROUND", ToolTab.Render, Command.BACKDROPS),
    RenderInspect("INSPECT", ToolTab.Render, listOf(Command.Section, Command.RealSize)),
    RenderOutput("PICTURE", ToolTab.Render, listOf(Command.SavePicture, Command.SharePicture)),
    PrintLoad("LOAD", ToolTab.Printing, listOf(Command.PrintHold, Command.PrintForce)),
    PrintSimulation("SIMULATION", ToolTab.Printing, listOf(Command.PrintSimulate, Command.PrintStress, Command.PrintWeak, Command.PrintBend)),
    PrintWays("ORIENTATION", ToolTab.Printing, listOf(Command.PrintBest, Command.PrintLay, Command.PrintSupports, Command.PrintLayers)),
    PrintOutput("OUTPUT", ToolTab.Printing, listOf(Command.Export)),
    Annotate("ANNOTATE", ToolTab.Drawing, listOf(Command.PaperSelect, Command.PaperDimension, Command.PaperOverall, Command.PaperDelete)),
    Views("VIEWS", ToolTab.Drawing, Command.VIEWS + Command.ArrangeViews),
    DrawingOutput("OUTPUT", ToolTab.Drawing, listOf(Command.SavePdf, Command.SaveDxf, Command.SharePdf)),
    PictureFile("PICTURE", ToolTab.Picture, listOf(Command.ImageOpen)),
    PictureEdit("EDIT", ToolTab.Picture, listOf(Command.ImageLook, Command.ImageCrop, Command.ImageErase, Command.ImageDraw, Command.ImageScale, Command.ImageRotate)),
    PictureUse("USE", ToolTab.Picture, listOf(Command.ImageToSketch, Command.ImageOnPlane)),
    ViewBar("VIEW BAR", ToolTab.View,
        listOf(Command.Fit, Command.ZoomIn, Command.ZoomOut, Command.Grid, Command.Section, Command.Display, Command.Items, Command.RoundMenu, Command.Focus, Command.Lock,
            Command.Undo, Command.Redo, Command.Save, Command.Measure, Command.RealSize, Command.LookAt, Command.Parameters, Command.Sizes),
        setOf(Command.Fit, Command.ZoomIn, Command.ZoomOut, Command.Grid, Command.Section, Command.Display, Command.Items, Command.RoundMenu, Command.Focus, Command.Lock));

    /** All of them are shown at first. */
    constructor(title: String, tab: ToolTab, commands: List<Command>) : this(title, tab, commands, commands.toSet())

    /** Constraints are small icons in two rows. */
    val title get() = tr(usual)
    val small get() = this == SketchConstraints || this == TreeRelations
    val first get() = Tools(commands.filter { it in shown }, commands.filter { it !in shown }.inOrder(tab.tree == true))
}

/** The commands of a section: beside each other in the toolbar in the order of the user, and the rest in its menu, from A to Z. */
data class Tools(val shown: List<Command>, val more: List<Command>) {
    fun text() = shown.joinToString(",") { it.name } + "|" + more.joinToString(",") { it.name }

    companion object {
        /** All sections of a layout. A tool may stand in another section of its tab; one that is stored nowhere, because it came with a newer version, stands where it does at first. */
        fun read(tree: Boolean, stored: (ToolGroup) -> String?): Map<ToolGroup, Tools> {
            val all = LinkedHashMap<ToolGroup, Tools>()
            for (tab in ToolGroup.entries.filter { it.tab.tree == null || it.tab.tree == tree }.groupBy { it.tab }.values) {
                val known = tab.flatMap { it.commands }
                val seen = HashSet<Command>()
                fun list(names: String) = names.split(',').mapNotNull { n -> known.firstOrNull { it.name == n && seen.add(it) } }
                for (section in tab) stored(section)?.takeIf { '|' in it }?.let { all[section] = Tools(list(it.substringBefore('|')), list(it.substringAfter('|'))) }
                for (section in tab) {
                    val new = section.commands.filter { it !in seen }
                    val old = all[section]
                    all[section] = Tools(old?.shown.orEmpty() + new.filter { it in section.shown }, (old?.more.orEmpty() + new.filter { it !in section.shown }).inOrder(section.tab.tree == true))
                }
            }
            return all
        }

        /** [command] taken from where it is and put into [section], at place [at] of the toolbar or into the menu */
        fun moved(all: Map<ToolGroup, Tools>, command: Command, section: ToolGroup, shown: Boolean, at: Int): Map<ToolGroup, Tools> = all.mapValues { (s, t) ->
            if (s.tab != section.tab) return@mapValues t
            val left = Tools(t.shown - command, t.more - command)
            if (s != section) left
            else if (shown) left.copy(shown = left.shown.toMutableList().also { it.add(at.coerceIn(0, it.size), command) })
            else left.copy(more = (left.more + command).inOrder(section.tab.tree == true))
        }
    }
}

/** As they are stored, which must not depend on the language */
private fun List<Command>.inOrder(tree: Boolean) = sortedBy { it.plainIn(tree).lowercase() }
/** From A to Z, as they are called in that layout; the empty place comes first. */
fun List<Command>.byName(): List<Command> {
    val order = Collator.getInstance(Locale.forLanguageTag(Texts.language.code)) // knows where Č and É stand
    return sortedWith(compareBy<Command> { it != Command.None }.thenBy(order) { it.title })
}
