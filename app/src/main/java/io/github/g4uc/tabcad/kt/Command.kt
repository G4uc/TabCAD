package io.github.g4uc.tabcad.kt

import io.github.g4uc.tabcad.kt.Picture.Tool as PictureTool
import io.github.g4uc.tabcad.kt.ui.Actions

/** Where a command makes sense. [Bar] is only for the bar of the view, the last four are modes with tools of their own; no marking menu holds these. */
enum class Where { Model, Sketch, Both, Bar, Studio, Printing, Paper, Image }

/**
 * Everything the marking menus and the toolbars can hold. The names are stored in the settings, so they must not
 * change. [tool] and [rule] are the numbers of SketchTool and Rule in C++, [nr] says which material, background or side it is.
 */
enum class Command(private val usual: String, val glyph: String, val place: Where = Where.Model, val kind: Kind? = null, val tool: Int = -1, val rule: Int = -1, private val short: String = usual, val nr: Int = 0) {
    None("Empty", "", Where.Both),
    Sketch("Create Sketch", "sketch", kind = Kind.Sketch),
    Extrude("Extrude", "extrude", kind = Kind.Extrude),
    Revolve("Revolve", "revolve", kind = Kind.Revolve),
    Sweep("Sweep", "sweep", kind = Kind.Sweep),
    Loft("Loft", "loft", kind = Kind.Loft),
    Box("Box", "block", kind = Kind.Box),
    Fillet("Fillet", "fillet", kind = Kind.Fillet),
    Chamfer("Chamfer", "chamfer", kind = Kind.Chamfer),
    Shell("Shell", "shell", kind = Kind.Shell),
    Move("Move", "move", kind = Kind.Move),
    Thread("Thread", "thread", kind = Kind.Thread),
    Hole("Hole", "hole", kind = Kind.Hole),
    RectangularPattern("Rectangular Pattern", "pattern", kind = Kind.Rectangular, short = "Pattern"),
    CircularPattern("Circular Pattern", "circular", kind = Kind.Circular, short = "Circular"),
    MirrorBody("Mirror", "mirror", kind = Kind.Mirror),
    Combine("Combine", "combine", kind = Kind.Combine),
    SplitBody("Split Body", "split", kind = Kind.Split, short = "Split"),
    Draft("Draft", "draft", kind = Kind.Draft),
    Rib("Rib", "rib", kind = Kind.Rib),
    MassProperties("Mass Properties", "mass", short = "Mass"),
    Configurations("Configurations", "configs", short = "Configs"),
    OffsetPlane("Offset Plane", "offsetplane", kind = Kind.OffsetPlane, short = "Plane"),
    AnglePlane("Plane at Angle", "angleplane", kind = Kind.AnglePlane, short = "At Angle"),
    Midplane("Midplane", "midplane", kind = Kind.Midplane),
    LinesPlane("Plane Through Two Lines", "linesplane", kind = Kind.LinesPlane, short = "Two Lines"),
    TangentPlane("Tangent Plane", "tangentplane", kind = Kind.TangentPlane, short = "Tangent"),
    AxisAlong("Axis Along Edge or Cylinder", "axis", kind = Kind.Axis, short = "Axis"),
    CrossAxis("Axis of Two Planes", "crossaxis", kind = Kind.CrossAxis, short = "Cross Axis"),
    NormalAxis("Upright Axis on a Face", "normalaxis", kind = Kind.NormalAxis, short = "Upright"),
    InsertPart("Insert Part", "insert", kind = Kind.Insert, short = "Insert"),
    Align("Align", "align", kind = Kind.Align),
    NewComponent("New Component", "newcomponent", short = "Component"),
    Ground("Ground", "ground", kind = Kind.Ground),
    RigidGroup("Rigid Group", "rigidgroup", kind = Kind.RigidGroup, short = "Group"),
    Joint("Joint", "joint", kind = Kind.Joint),
    AsBuiltJoint("As-Built Joint", "asbuilt", kind = Kind.AsBuilt, short = "As-Built"),
    JointOrigin("Joint Origin", "jointorigin", kind = Kind.JointOrigin, short = "Origin"),
    DriveJoints("Drive Joints", "drive", short = "Drive"),
    MotionLink("Motion Link", "motionlink", short = "Link"),
    ContactSet("Contact Set", "contact", kind = Kind.Contact, short = "Contact"),
    Interference("Interference", "interference", short = "Interfere"),
    PartsList("Parts List", "partslist", short = "Parts List"),
    ExplodedView("Exploded View", "exploded", short = "Exploded"),
    Measure("Measure", "measure"),
    Section("Section Analysis", "section", Where.Both, short = "Section"),
    /** On until somebody zooms */
    RealSize("Real Size", "realsize"),
    Parameters("Parameters", "fx"),
    Render("Render", "render"),
    Drawing("Drawing", "drawing"),
    Print("3D Print", "print"),
    Export("Export", "export"),
    Picture("Picture", "picture"),

    Select("Select", "select", Where.Sketch, tool = 0),
    Line("Line", "line", Where.Sketch, tool = 1),
    Rectangle("Rectangle", "rectangle", Where.Sketch, tool = 2),
    Circle("Circle", "circle", Where.Sketch, tool = 3),
    Arc("Arc", "arc", Where.Sketch, tool = 4),
    Polygon("Polygon", "polygon", Where.Sketch, tool = 5),
    Slot("Slot", "slot", Where.Sketch, tool = 6),
    Point("Point", "point", Where.Sketch, tool = 7),
    Trim("Trim", "trim", Where.Sketch, tool = 8),
    Corner("Fillet", "fillet", Where.Sketch, tool = 9),
    Mirror("Mirror", "mirror", Where.Sketch, tool = 10),
    Dimension("Dimension", "dimension", Where.Sketch, tool = 11),
    Freehand("Freehand", "freehand", Where.Sketch, tool = 13),
    /** Only a switch in the window of [Line]; it stands in no toolbar or list. */
    Centerline("Centerline", "centerline", Where.Sketch, tool = 14),
    Text("Text", "text", Where.Sketch, tool = 15),
    Ellipse("Ellipse", "ellipse", Where.Sketch, tool = 16),
    Spline("Spline", "spline", Where.Sketch, tool = 17),
    Offset("Offset", "offset", Where.Sketch, tool = 18),
    ImportSvg("Import SVG", "importsvg", Where.Both),
    Project("Project", "project", Where.Sketch),
    Coincident("Coincident", "coincident", Where.Sketch, rule = 0),
    Horizontal("Horizontal", "horizontal", Where.Sketch, rule = 2),
    Vertical("Vertical", "vertical", Where.Sketch, rule = 3),
    Parallel("Parallel", "parallel", Where.Sketch, rule = 4),
    Perpendicular("Perpendicular", "perpendicular", Where.Sketch, rule = 5),
    Equal("Equal", "equal", Where.Sketch, rule = 6),
    Tangent("Tangent", "tangent", Where.Sketch, rule = 7),
    Midpoint("Midpoint", "midpoint", Where.Sketch, rule = 8),
    Symmetric("Symmetry", "symmetric", Where.Sketch, rule = 9),
    Collinear("Collinear", "collinear", Where.Sketch, rule = 10),
    Concentric("Concentric", "concentric", Where.Sketch, rule = 11),
    Fix("Fix", "fix", Where.Sketch, rule = 12),
    Construction("Construction", "construction", Where.Sketch),
    Delete("Delete", "delete", Where.Sketch),
    LookAt("Look At", "lookat", Where.Sketch),
    Finish("Finish Sketch", "check", Where.Sketch),

    Undo("Undo", "undo", Where.Both),
    Redo("Redo", "redo", Where.Both),
    Clear("Clear", "close"),
    Fit("Fit", "fit", Where.Both),
    Top("Top", "cubetop"),
    Front("Front", "cubefront"),
    Right("Right", "cuberight"),
    Grid("Grid", "grid", Where.Both),
    Body("Body", "eye", Where.Both),
    /** A menu of [Shows] in the bar of the view */
    Display("Display Style", "showsedges", Where.Bar),
    /** Planes, axes and sketches; only with its menu, see DisplayButton */
    Items("Hide/Show Items", "items", Where.Bar),
    Save("Save", "save", Where.Both),
    ZoomIn("Zoom in", "plus", Where.Bar),
    ZoomOut("Zoom out", "minus", Where.Bar),
    RoundMenu("Commands", "wheel", Where.Bar),
    Focus("Focus mode", "focus", Where.Bar),
    Lock("Lock touches", "lock", Where.Bar),
    /** The sizes of what is selected stay on the part until it is switched off. */
    Sizes("Show Sizes", "sizes", Where.Bar),
    NewFile("New File", "file"),
    Open("Open", "folder"),
    /** An Extrude that begins as a cut; only the layout with the tree shows it. */
    Cut("Extruded Cut", "cut", kind = Kind.Extrude),

    // The tools of the modes, in the order of their enums and of Side in core/drawing/Drawing.h
    MaterialPlastic("Plastic", "ball", Where.Studio, nr = 0), MaterialGlossy("Glossy", "ball", Where.Studio, nr = 1), MaterialRubber("Rubber", "ball", Where.Studio, nr = 2), MaterialAluminium("Aluminium", "ball", Where.Studio, nr = 3), MaterialSteel("Steel", "ball", Where.Studio, nr = 4),
    MaterialBrass("Brass", "ball", Where.Studio, nr = 5), MaterialCopper("Copper", "ball", Where.Studio, nr = 6), MaterialGold("Gold", "ball", Where.Studio, nr = 7), MaterialGlass("Glass", "ball", Where.Studio, nr = 8), MaterialWood("Wood", "ball", Where.Studio, nr = 9),
    BackdropStudio("Studio", "paper", Where.Studio, nr = 0), BackdropWhite("White", "paper", Where.Studio, nr = 1), BackdropDark("Dark", "paper", Where.Studio, nr = 2),
    BackdropSky("Sky", "paper", Where.Studio, nr = 3), BackdropWarm("Warm", "paper", Where.Studio, nr = 4), BackdropNone("None", "paper", Where.Studio, nr = 5),
    SavePicture("Save", "picture", Where.Studio), SharePicture("Share", "share", Where.Studio),
    PrintForce("Force", "force", Where.Printing), PrintHold("Hold", "ground", Where.Printing),
    PrintSimulate("Simulate", "simulate", Where.Printing), PrintStress("Stress", "stress", Where.Printing), PrintWeak("Weak spots", "weak", Where.Printing), PrintBend("Bend", "bend", Where.Printing),
    PrintBest("Best", "best", Where.Printing), PrintLay("Lay on face", "lay", Where.Printing), PrintSupports("Supports", "supports", Where.Printing), PrintLayers("Layers", "layers", Where.Printing),
    PaperSelect("Select", "select", Where.Paper), PaperDimension("Dimension", "dimension", Where.Paper), PaperOverall("Overall", "block", Where.Paper), PaperDelete("Delete", "delete", Where.Paper),
    ViewFront("Front", "cube", Where.Paper, nr = 0), ViewTop("Top", "cube", Where.Paper, nr = 1), ViewLeft("Left", "cube", Where.Paper, nr = 2), ViewRight("Right", "cube", Where.Paper, nr = 3),
    ViewBottom("Bottom", "cube", Where.Paper, nr = 4), ViewBack("Back", "cube", Where.Paper, nr = 5), ViewIso("Iso", "cube", Where.Paper, nr = 6), ArrangeViews("Arrange", "fit", Where.Paper),
    SavePdf("PDF", "paper", Where.Paper), SaveDxf("DXF", "paper", Where.Paper), SharePdf("Share PDF", "share", Where.Paper),
    ImageOpen("Open", "folder", Where.Image), ImageLook("Look", "select", Where.Image), ImageCrop("Crop", "rectangle", Where.Image), ImageErase("Erase", "delete", Where.Image), ImageDraw("Draw", "freehand", Where.Image),
    ImageScale("Scale", "measure", Where.Image), ImageRotate("Rotate", "circular", Where.Image), ImageToSketch("To Sketch", "sketch", Where.Image), ImageOnPlane("On Plane", "offsetplane", Where.Image);

    val title get() = titleIn(treeStyle)
    fun titleIn(tree: Boolean) = tr(plainIn(tree))
    /** The same in English */
    fun plainIn(tree: Boolean) = if (tree) TREE_COMMANDS[this] ?: usual else usual
    val brief get() = if (treeStyle) TREE_BRIEF[this]?.let { tr(it) } ?: title else tr(short)

    /** What it paints with, or null */
    val material get() = if (this in MATERIALS) Material.entries[nr] else null
    /** The background it chooses, a place in [Studio.BACKDROPS], or -1 */
    val backdrop get() = if (this in BACKDROPS) nr else -1
    /** It is shown as what it gives and not as an icon. */
    val isSwatch get() = material != null || backdrop >= 0
    /** What the pen then does on a picture */
    private val pictureTool get() = when (this) { ImageLook -> PictureTool.Look; ImageCrop -> PictureTool.Crop; ImageErase -> PictureTool.Erase; ImageDraw -> PictureTool.Draw; ImageScale -> PictureTool.Measure; else -> null }

    fun fits(sketching: Boolean) = place == Where.Both || place == if (sketching) Where.Sketch else Where.Model

    fun enabled(work: Workspace): Boolean {
        val part = work.current ?: return this == NewFile || this == Open
        when (place) {
            Where.Studio -> { val s = work.studio ?: return false; return if (this == SavePicture || this == SharePicture) !s.making else backdrop >= 0 || !s.part.busy }
            Where.Printing -> { val p = work.print ?: return false; return when (this) { PrintSimulate, PrintStress, PrintWeak, PrintBend -> p.problem == null && (p.now?.holds ?: 0.0) > 0; PrintBest -> p.best != null; else -> true } }
            Where.Paper -> {
                val sheet = work.sheet ?: return false
                val paper = sheet.paper ?: return false
                return !sheet.part.busy && if (this == PaperDelete) paper.view >= 0 || paper.dimension >= 0 else this !in VIEWS || paper.views != setOf(nr)
            }
            Where.Image -> {
                val picture = work.picture ?: return false
                return this == ImageOpen || picture.bitmap != null && when (this) {
                    ImageToSketch -> !picture.part.busy && !picture.tracing && (picture.outlines?.count ?: 0) > 0
                    ImageOnPlane -> !picture.part.busy
                    else -> true
                }
            }
            Where.Bar -> return if (this == Sizes) work.sizing || !part.isMesh && (part.hasBody || part.areas > 0) && work.studio == null && work.print == null && work.scene.sketch == null else this != Display || work.studio == null && work.print == null // Render has its own look, and 3D Print needs the walls
            else -> Unit
        }
        val sketch = work.scene.sketch
        if (sketch != null && (this == Extrude || this == Cut && part.hasBody || this == Revolve || this == Sweep || this == Loft)) return !part.busy && sketch.pickedAreas > 0 // it finishes the sketch
        if (!fits(sketch != null) || (work.sheet != null || work.picture != null) && this !in ON_PAPER || work.studio != null && this !in IN_STUDIO || work.print != null && this !in IN_PRINT) return false
        return when (this) {
            None -> false
            Box -> part.canEdit && !part.hasBody
            Combine -> part.canEdit && part.browser.count { it.kind == "body" } > 1
            Fillet, Chamfer, Shell, Move, Thread, Hole, RectangularPattern, CircularPattern, MirrorBody, SplitBody, Draft, TangentPlane, Align, Ground, JointOrigin -> part.canEdit && part.hasBody
            Joint, AsBuiltJoint, RigidGroup, ContactSet -> part.canEdit && part.browser.count { it.kind == "body" } > 1
            Interference, ExplodedView -> !part.busy && part.browser.count { it.kind == "body" } > 1
            DriveJoints -> part.canEdit && part.steps.any { it.isJoint }
            MotionLink -> part.canEdit && part.steps.count { it.isJoint } > 1
            Rib -> part.canEdit && part.hasBody && part.steps.any { it.isSketch }
            MassProperties -> !part.busy && !part.isMesh && part.hasBody
            Configurations -> part.canEdit
            PartsList -> !part.busy && !part.isMesh && part.hasBody
            NewComponent -> part.canEdit
            OffsetPlane, AnglePlane, Midplane, LinesPlane, CrossAxis, NormalAxis, AxisAlong, InsertPart -> part.canEdit
            Cut -> part.canEdit && part.hasBody
            Extrude, Revolve, Sweep, Loft -> part.canEdit && (part.hasBody || part.areas > 0)
            Sketch, Parameters, Save, ImportSvg, Picture -> part.canEdit
            Drawing -> part.canEdit && part.hasBody
            Measure -> !part.busy && !part.isMesh && (part.hasBody || part.areas > 0)
            Print, Export, Render -> !part.busy && part.hasBody
            RealSize -> part.hasBody
            Section -> if (sketch != null) part.section != null else !part.busy && part.hasBody
            Undo -> work.picture?.run { before.isNotEmpty() } ?: sketch?.canUndo ?: part.canUndo
            Redo -> work.picture?.run { after.isNotEmpty() } ?: sketch?.canRedo ?: part.canRedo
            Clear -> work.scene.selected.isNotEmpty()
            Delete -> sketch != null && (sketch.selected > 0 || sketch.text != 0)
            Project -> part.hasBody
            Finish -> !part.busy
            else -> true
        }
    }

    /** Highlighted in the toolbar */
    fun lit(work: Workspace): Boolean {
        when (place) {
            Where.Studio -> { val s = work.studio ?: return false; return if (this == SavePicture) s.making else if (backdrop >= 0) s.backdrop == nr else material != null && s.paint()?.material == material }
            Where.Printing -> { val p = work.print ?: return false; return when (this) { PrintForce -> p.pick == PrintPick.Loaded; PrintHold -> p.pick == PrintPick.Held; PrintLay -> p.pick == PrintPick.Lay; PrintStress -> p.show == PrintShow.Stress; PrintWeak -> p.show == PrintShow.Weak; PrintBend -> p.show == PrintShow.Bend; PrintSupports -> p.supports; PrintLayers -> p.layers; PrintBest -> p.best != null && p.chosen == p.best?.key; else -> p.show != PrintShow.Plain } }
            Where.Paper -> { val sheet = work.sheet ?: return false; return when (this) { PaperSelect -> !sheet.dimensioning; PaperDimension -> sheet.dimensioning; PaperOverall -> sheet.paper?.overall == true; else -> this in VIEWS && sheet.paper?.views?.contains(nr) == true } }
            Where.Image -> { val picture = work.picture ?: return false; return pictureTool != null && picture.bitmap != null && picture.tool == pictureTool }
            Where.Bar -> return this == Focus && work.focused || this == Sizes && work.sizing || this == Lock && work.locked
            else -> when (this) {
                RealSize -> return work.scene.real
                Grid -> return work.scene.gridVisible
                Section -> return work.current?.section != null
                else -> Unit
            }
        }
        val s = work.scene.sketch ?: return if (this == Measure) work.measuring else if (work.bench != null) work.bench?.tool == this else kind != null && work.form?.kind == kind && (kind != Kind.Extrude || !treeStyle || (this == Cut) == (work.form?.values?.get("operation") == "cut"))
        return when {
            work.scene.projecting -> this == Project
            tool >= 0 -> s.tool == tool || this == Line && s.tool == Centerline.tool
            rule >= 0 -> s.tool == CONSTRAIN && s.rule == rule
            else -> this == Construction && s.construction
        }
    }

    fun run(work: Workspace, actions: Actions) {
        if (!enabled(work)) return
        val scene = work.scene
        material?.let { work.paint(Paint(it)); return }
        pictureTool?.let { work.picture?.tool = it; return }
        if (backdrop >= 0) { work.studio?.backdrop = nr; work.studioChanged("backdrop $nr"); return }
        if (this in VIEWS) { work.draw("view $nr"); return }
        when (this) {
            None -> Unit
            RealSize -> work.toggleRealSize()
            SavePicture -> work.savePicture()
            SharePicture -> work.sharePicture(actions::sharePicture)
            PaperSelect, PaperDimension -> { work.sheet?.dimensioning = this == PaperDimension; work.draw("clear") }
            PaperOverall -> work.draw("overall ${if (work.sheet?.paper?.overall == true) 0 else 1}")
            PaperDelete -> work.draw("delete")
            ArrangeViews -> work.draw("arrange")
            SavePdf, SaveDxf -> work.sheet?.let { actions.export(it.part, if (this == SavePdf) Output.Pdf else Output.Dxf) }
            SharePdf -> work.sheet?.let { actions.share(it.part, Output.Pdf) }
            ImageOpen -> actions.pickPicture()
            ImageRotate -> work.picture?.let { it.turn(); work.trace(it) }
            ImageToSketch -> work.pictureToSketch()
            ImageOnPlane -> work.pictureOnPlane()
            Parameters -> work.parametersOpen = true
            NewComponent -> work.newComponent()
            DriveJoints, MotionLink, Interference, PartsList, ExplodedView, MassProperties, Configurations -> work.toggleBench(this)
            InsertPart -> work.files = FileWindow(null, inserts = true)
            Measure -> if (work.measuring) work.closeMeasure() else work.openMeasure()
            Section -> work.toggleSection()
            Sizes -> work.showSizes(!work.sizing)
            Render -> work.openRender()
            Drawing -> work.openDrawing()
            Print -> work.go(Mode.Print)
            PrintForce, PrintHold, PrintLay -> { val pick = if (this == PrintForce) PrintPick.Loaded else if (this == PrintHold) PrintPick.Held else PrintPick.Lay; work.printPick(if (work.print?.pick == pick) null else pick) }
            PrintSimulate -> work.printLook(if (work.print?.show == PrintShow.Plain) PrintShow.Stress else PrintShow.Plain)
            PrintStress -> work.printLook(PrintShow.Stress)
            PrintWeak -> work.printLook(PrintShow.Weak)
            PrintBend -> work.printLook(PrintShow.Bend)
            PrintBest -> work.print?.best?.let { work.printChoose(it.key) }
            PrintSupports -> work.printSupports()
            PrintLayers -> work.printLayers()
            Export -> work.openExport()
            Picture -> work.openPicture()
            Undo -> work.undo()
            Redo -> work.redo()
            Clear -> scene.clearSelection()
            Fit -> scene.fit()
            ZoomIn -> scene.zoom(1.3f)
            ZoomOut -> scene.zoom(1 / 1.3f)
            RoundMenu -> scene.openMenu()
            Focus -> work.focus(!work.focused)
            Lock -> work.lock(!work.locked)
            Top -> scene.turnTo(-90f, 90f)
            Front -> scene.turnTo(-90f, 0f)
            Right -> scene.turnTo(0f, 0f)
            Grid -> scene.toggleGrid()
            Body -> scene.toggleBody()
            Items -> scene.toggleOrigin()
            Display -> scene.showAs(Shows.entries[(scene.shows.ordinal + 1) % Shows.entries.size]) // only without its menu
            Save -> work.current?.let(actions::save)
            NewFile -> work.newFile()
            Open -> actions.open()
            Project -> scene.project(true)
            Construction -> scene.sketchDo(Native.SKETCH_CONSTRUCTION)
            Delete -> scene.sketchDo(Native.SKETCH_DELETE)
            LookAt -> scene.lookAtSketch()
            Finish -> work.finishSketch()
            ImportSvg -> actions.pickSvg()
            else -> when {
                this == Cut -> work.start(Kind.Extrude, mapOf("operation" to "cut", "distance" to "-10")) // from the face into the part
                this == Extrude && treeStyle -> work.start(Kind.Extrude, mapOf("operation" to "auto", "distance" to "10"))
                kind != null -> work.start(kind)
                rule >= 0 -> scene.constrain(rule)?.let { work.current?.tell(it); work.note(core(it), false) }
                tool >= 0 -> scene.useTool(tool)
            }
        }
    }

    companion object {
        const val CONSTRAIN = 12
        private val ON_PAPER = setOf(Undo, Redo, Save, NewFile, Open) // while a drawing or a picture is shown
        private val IN_STUDIO = ON_PAPER + setOf(Fit, Top, Front, Right, Clear, Section, RealSize) // in the Render mode
        private val IN_PRINT = setOf(Save, NewFile, Open, Fit, Top, Front, Right, RealSize, Grid, Export) // in 3D Print the part must stay as it is
        val MATERIALS = entries.filter { it.name.startsWith("Material") }
        val BACKDROPS = entries.filter { it.name.startsWith("Backdrop") }
        val VIEWS = listOf(ViewFront, ViewTop, ViewLeft, ViewRight, ViewBottom, ViewBack, ViewIso)
    }
}
