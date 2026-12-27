package io.github.g4uc.tabcad.kt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.ToolGroup
import io.github.g4uc.tabcad.kt.Workspace

private enum class TreeTab(val title: String) { Features("Features"), Sketch("Sketch"), Evaluate("Evaluate"), Assembly("Assembly") }

private val REFERENCE = listOf(Command.OffsetPlane, Command.AnglePlane, Command.Midplane, Command.TangentPlane, Command.AxisAlong, Command.CrossAxis, Command.NormalAxis)

/** The toolbar of the layout with the tree: large tools and stacks of small ones, with the tabs below them. */
@Composable
fun TreeRibbon(work: Workspace, actions: Actions) {
    val c = LocalPalette.current
    val sketching = work.scene.sketch != null
    var tab by rememberSaveable { mutableStateOf(TreeTab.Features) }
    LaunchedEffect(sketching) { if (sketching) tab = TreeTab.Sketch else if (tab == TreeTab.Sketch) tab = TreeTab.Features }
    @Composable fun big(command: Command) = BigTool(command, work, actions)
    @Composable fun stack(vararg commands: Command) = Stack(commands.toList(), work, actions, if (tab == TreeTab.Sketch) 112.dp else if (Command.Move in commands) 148.dp else 128.dp)
    Column(Modifier.fillMaxWidth().height(112.dp).background(c.panel)) {
        key(tab) {
            Row(Modifier.fillMaxWidth().height(83.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
                when (tab) {
                    TreeTab.Features -> {
                        big(Command.Extrude); big(Command.Revolve); stack(Command.Sweep, Command.Loft, Command.Box); Bar()
                        big(Command.Cut); big(Command.Thread); Bar()
                        big(Command.Fillet); big(Command.RectangularPattern); stack(Command.Chamfer, Command.Shell, Command.CircularPattern); stack(Command.MirrorBody, Command.Combine, Command.SplitBody); Bar()
                        ReferenceGeometry(work, actions); stack(Command.Move, Command.ImportSvg, Command.Parameters)
                    }
                    TreeTab.Sketch -> {
                        big(if (sketching) Command.Finish else Command.Sketch); big(Command.Dimension); Bar()
                        stack(Command.Line, Command.Rectangle, Command.Slot); stack(Command.Circle, Command.Arc, Command.Polygon); stack(Command.Spline, Command.Ellipse, Command.Text); stack(Command.Corner, Command.Point, Command.Freehand); Bar()
                        big(Command.Trim); big(Command.Project); stack(Command.Offset, Command.Mirror, Command.Construction); Bar()
                        SmallTools(ToolGroup.SketchConstraints.commands, work, actions); Bar()
                        stack(Command.Select, Command.Delete, Command.LookAt)
                    }
                    TreeTab.Evaluate -> {
                        big(Command.Measure); big(Command.Section); big(Command.Interference); Bar()
                        big(Command.Render); big(Command.Drawing); big(Command.Picture); big(Command.Print)
                    }
                    TreeTab.Assembly -> {
                        big(Command.InsertPart); big(Command.Joint); stack(Command.AsBuiltJoint, Command.JointOrigin, Command.Align); Bar()
                        big(Command.NewComponent); stack(Command.Move, Command.Ground, Command.RigidGroup); Bar()
                        stack(Command.DriveJoints, Command.MotionLink, Command.ContactSet); Bar()
                        big(Command.ExplodedView); big(Command.PartsList); big(Command.Interference)
                    }
                }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().height(27.dp).background(c.bar)) {
            for (t in TreeTab.entries) Pressable({ tab = t }, Modifier.height(27.dp), idle = if (t == tab) c.panel else Color.Transparent, hint = "${t.title} tab") {
                Label(t.title, Modifier.padding(horizontal = 16.dp), 13, if (t == tab) c.accent else c.text, bold = t == tab)
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}

@Composable
private fun Bar() = Spacer(Modifier.padding(horizontal = 3.dp).size(1.dp, 66.dp).background(LocalPalette.current.line))

/** A large picture with its name in two lines */
@Composable
private fun BigTool(command: Command, work: Workspace, actions: Actions) = Big(command.glyph, command.title, command.enabled(work), command.lit(work)) { command.run(work, actions) }

@Composable
private fun Big(glyph: String, title: String, on: Boolean, lit: Boolean, onClick: () -> Unit) {
    val c = LocalPalette.current
    Pressable(onClick, Modifier.height(78.dp).widthIn(min = 60.dp), on, lit, border = if (lit) c.accent else Color.Transparent) {
        Column(Modifier.padding(horizontal = 4.dp).height(74.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(glyph, if (on) c.text else c.off, if (on) c.accent else c.off, 32.dp, Modifier.padding(top = 2.dp))
            Label(title, Modifier.padding(top = 4.dp).widthIn(max = 74.dp), 12, if (on) c.text else c.off, lines = 2, align = TextAlign.Center)
        }
    }
}

/** Three small tools below each other */
@Composable
private fun Stack(commands: List<Command>, work: Workspace, actions: Actions, width: Dp) {
    val c = LocalPalette.current
    Column(Modifier.width(width)) {
        for (t in commands) {
            val on = t.enabled(work)
            val lit = t.lit(work)
            Pressable({ t.run(work, actions) }, Modifier.fillMaxWidth().height(26.dp), on, lit, border = if (lit) c.accent else Color.Transparent) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(t.glyph, if (on) c.text else c.off, if (on) c.accent else c.off, 19.dp)
                    Label(t.title, Modifier.weight(1f).padding(start = 5.dp), 12, if (on) c.text else c.off)
                }
            }
        }
    }
}

@Composable
private fun ReferenceGeometry(work: Workspace, actions: Actions) {
    var open by remember { mutableStateOf(false) }
    Box {
        Big("offsetplane", "Reference Geometry", REFERENCE.any { it.enabled(work) }, REFERENCE.any { it.lit(work) }) { open = true }
        MenuPopup(open, { open = false }, 80.dp) { for (t in REFERENCE) PictureItem(t.title, t.enabled(work), t.glyph) { open = false; t.run(work, actions) } }
    }
}

private enum class PanePage(val glyph: String, val hint: String) { Features("tree", "FEATURES list"), Properties("properties", "PROPERTIES"), Bodies("block", "BODIES list") }

/** The pane at the left. The window of a command comes to the front in it, and the tree again when that is done. */
@Composable
fun TreePane(work: Workspace, modifier: Modifier, window: @Composable (Modifier) -> Unit) {
    val c = LocalPalette.current
    val busy = work.scene.sketch != null || work.sectioning || work.studio != null || work.measuring || work.bench != null || work.form != null
    var page by rememberSaveable { mutableStateOf(PanePage.Features) }
    val focus = LocalFocusManager.current
    LaunchedEffect(busy, work.form) { page = if (busy) PanePage.Properties else if (page == PanePage.Properties) PanePage.Features else page }
    Row(modifier.fillMaxHeight().background(c.panel)) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(36.dp).background(c.bar)) {
                for (p in PanePage.entries) IconButton(p.glyph, p.hint, { focus.clearFocus(); page = p }, enabled = p != PanePage.Properties || busy, lit = p == page, size = 36.dp)
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            CompositionLocalProvider(LocalDocked provides true) { BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val most = maxHeight - 34.dp
                val front = page == PanePage.Properties
                // It is only not placed while a list is in front, because it makes the preview and answers the key Back
                if (busy) Box(Modifier.layout { content, space -> content.measure(space).let { layout(it.width, it.height) { if (front) it.place(0, 0) } } }) { window(Modifier.fillMaxWidth()) }
                when {
                    front && busy -> Unit
                    page == PanePage.Bodies -> Browser(work, Modifier.fillMaxWidth(), docked = true)
                    else -> Column(Modifier.fillMaxSize()) { FeatureTree(work, most) }
                }
            } }
        }
        Spacer(Modifier.width(1.dp).fillMaxHeight().background(c.line))
    }
}
