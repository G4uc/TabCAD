package io.github.g4uc.tabcad.kt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.PANE
import io.github.g4uc.tabcad.kt.STRIP
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.Tip
import io.github.g4uc.tabcad.kt.ToolGroup
import io.github.g4uc.tabcad.kt.ToolTab
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.byName
import io.github.g4uc.tabcad.kt.paneBusy
import io.github.g4uc.tabcad.kt.paneCalled
import io.github.g4uc.tabcad.kt.paneDropped
import io.github.g4uc.tabcad.kt.paneOpen
import io.github.g4uc.tabcad.kt.paneWide
import io.github.g4uc.tabcad.kt.tipIn
import io.github.g4uc.tabcad.kt.tr

/** They are large, all others stand in stacks. */
private val LARGE = setOf(Command.Extrude, Command.Revolve, Command.Cut, Command.Hole, Command.Thread, Command.Fillet, Command.RectangularPattern, Command.Dimension, Command.Trim, Command.Offset, Command.Project, Command.Measure, Command.Section, Command.Interference, Command.RealSize,
    Command.Render, Command.Drawing, Command.Picture, Command.Print, Command.InsertPart, Command.Joint, Command.NewComponent, Command.ExplodedView, Command.PartsList)

/** The toolbar of the layout with the tree: large tools and stacks of small ones, with the tabs below them. */
@Composable
fun TreeRibbon(work: Workspace, actions: Actions) {
    val c = LocalPalette.current
    val sketching = work.scene.sketch != null
    var tab by rememberSaveable { mutableStateOf(ToolTab.TreeFeatures) }
    LaunchedEffect(sketching) { if (sketching) tab = ToolTab.TreeSketch else if (tab == ToolTab.TreeSketch) tab = ToolTab.TreeFeatures }
    Column(Modifier.fillMaxWidth().height(112.dp).background(c.panel)) {
        key(tab) {
            ToolRow(Modifier.fillMaxWidth().height(83.dp), 3.dp, 6.dp) {
                if (tab == ToolTab.TreeSketch) BigTool(if (sketching) Command.Finish else Command.Sketch, work, actions) // always there, because nothing else ends a sketch
                TreeSections(tab, work, actions)
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().height(27.dp).background(c.bar)) {
            for (t in ToolTab.entries) if (t.tree == true) Pressable({ tab = t }, Modifier.height(27.dp), idle = if (t == tab) c.panel else Color.Transparent, hint = tr("{0} tab", t.title)) {
                Label(t.title, Modifier.padding(horizontal = 16.dp), 13, if (t == tab) c.accent else c.text, bold = t == tab)
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}

/** The sections of a tab, as the user wants them: large tools, and up to three small ones below each other where they follow one another */
@Composable
private fun TreeSections(tab: ToolTab, work: Workspace, actions: Actions) {
    var first = true
    var closed = false // the section before is a single tool
    for (section in ToolGroup.entries) {
        val tools = actions.settings.treeTools[section] ?: section.first
        if (section.tab != tab || tools.shown.isEmpty() && tools.more.isEmpty()) continue
        key(section) {
            val single = tools.shown.isEmpty()
            if (!first && !(single && closed)) Bar()
            first = false
            closed = single
            if (section == ToolGroup.TreeReference && tools.more.isNotEmpty()) ReferenceGeometry(tools.more.byName(), work, actions)
            if (section.small) { if (tools.shown.isNotEmpty()) SmallTools(tools.shown, work, actions) }
            else {
                val row = ArrayList<List<Command>>()
                for (t in tools.shown) if (t in LARGE || row.isEmpty() || row.last().size == 3 || row.last()[0] in LARGE) row.add(listOf(t)) else row[row.lastIndex] = row.last() + t
                for (some in row) if (some[0] in LARGE) BigTool(some[0], work, actions) else Stack(some, work, actions, some.maxOf { it.title.length }.let { if (it > 18) 176.dp else if (it > 16 || Command.Move in some) 148.dp else if (tab == ToolTab.TreeSketch) 112.dp else 128.dp })
            }
            if (section == ToolGroup.TreeReference) Unit else if (single) GroupTool(section, tools.more.byName(), work, actions, 78) else MoreTools(section, tools.more.byName(), work, actions, 78)
        }
    }
}

@Composable
private fun Bar() = Spacer(Modifier.padding(horizontal = 3.dp).size(1.dp, 66.dp).background(LocalPalette.current.line))

/** A large picture with its name in two lines */
@Composable
private fun BigTool(command: Command, work: Workspace, actions: Actions) = Big(command.glyph, command.title, command.enabled(work), command.lit(work), command.tipIn(work)) { command.run(work, actions) }

@Composable
private fun Big(glyph: String, title: String, on: Boolean, lit: Boolean, tip: Tip? = null, onClick: () -> Unit) {
    val c = LocalPalette.current
    Pressable(onClick, Modifier.height(78.dp).widthIn(min = 60.dp), on, lit, border = if (lit) c.accent else Color.Transparent, tip = tip) {
        Column(Modifier.padding(horizontal = 4.dp).height(74.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(glyph, if (on) c.text else c.off, if (on) c.accent else c.off, 32.dp, Modifier.padding(top = 2.dp))
            Label(title, Modifier.padding(top = 4.dp).widthIn(max = if (title.length > 26) 94.dp else 74.dp), 12, if (on) c.text else c.off, lines = 2, align = TextAlign.Center, fit = true)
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
            Pressable({ t.run(work, actions) }, Modifier.fillMaxWidth().height(26.dp), on, lit, border = if (lit) c.accent else Color.Transparent, tip = t.tipIn(work), tipBeside = true) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(t.glyph, if (on) c.text else c.off, if (on) c.accent else c.off, 19.dp)
                    Label(t.title, Modifier.weight(1f).padding(start = 5.dp), 12, if (on) c.text else c.off, fit = true)
                }
            }
        }
    }
}

@Composable
private fun ReferenceGeometry(more: List<Command>, work: Workspace, actions: Actions) {
    var open by remember { mutableStateOf(false) }
    Box {
        Big("offsetplane", tr("Reference Geometry"), more.any { it.enabled(work) }, more.any { it.lit(work) }) { open = true }
        MenuPopup(open, { open = false }, 80.dp) { for (t in more) PictureItem(t.title, t.enabled(work), t.glyph, tip = t.tipIn(work)) { open = false; t.run(work, actions) } }
    }
}

private enum class PanePage(val glyph: String, private val usual: String) { Features("tree", "FEATURES list"), Properties("properties", "PROPERTIES"), Bodies("block", "BODIES list"); val hint get() = tr(usual) }

/** The pane at the left. The window of a command comes to the front in it, and the tree again when that is done. */
@Composable
fun TreePane(work: Workspace, settings: Settings, wide: Int, window: @Composable (Modifier) -> Unit) {
    val c = LocalPalette.current
    val busy = work.scene.sketch != null || work.sectioning || work.looking || work.measuring || work.bench != null || work.form != null
    var page by rememberSaveable { mutableStateOf(PanePage.Features) }
    val focus = LocalFocusManager.current
    LaunchedEffect(busy, work.form) { page = if (busy) PanePage.Properties else if (page == PanePage.Properties) PanePage.Features else page; paneBusy = busy; paneCalled = busy }
    DisposableEffect(Unit) { onDispose { paneBusy = false; paneCalled = false } }
    val resources = LocalContext.current.resources
    val open = paneOpen
    var edge by remember { mutableStateOf<Float?>(null) } // where it is dragged to, in dp
    fun drop(x: Float) { focus.clearFocus(); val to = paneDropped(x, resources); settings.keepPane(to ?: paneWide, to == null) }
    Box(Modifier.zIndex(1f).width(wide.dp).fillMaxHeight().background(c.panel)) {
    // A folded pane is only not placed: the window of a command makes the preview and answers the key Back
    Row(Modifier.fillMaxSize().layout { content, space ->
        val it = content.measure(if (open) space else Constraints.fixed(PANE.dp.roundToPx(), space.maxHeight))
        layout(space.maxWidth, space.maxHeight) { if (open) it.place(0, 0) }
    }) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(36.dp).background(c.bar)) {
                for (p in PanePage.entries) IconButton(p.glyph, p.hint, { focus.clearFocus(); page = p }, enabled = (p != PanePage.Properties || busy) && (work.print == null || p == page), lit = p == page, size = 36.dp)
                Spacer(Modifier.weight(1f))
                IconButton("left", tr("Hide the pane"), { focus.clearFocus(); settings.keepPane(paneWide, true) }, size = 36.dp)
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
        PaneEdge(wide, { edge = it }, ::drop) { settings.keepPane(PANE, false) }
    }
    if (!open) Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            IconButton("right", tr("Show the pane"), { settings.keepPane(paneWide, false) }, size = 36.dp)
            for (p in PanePage.entries) IconButton(p.glyph, p.hint, { page = p; settings.keepPane(paneWide, false) }, enabled = (p != PanePage.Properties || busy) && (work.print == null || p == page), size = 36.dp)
            PaneEdge(wide, { edge = it }, ::drop) { settings.keepPane(PANE, false) }
        }
    }
    edge?.let { Spacer(Modifier.offset((paneDropped(it, resources) ?: STRIP).dp - 3.dp).width(3.dp).fillMaxHeight().background(c.accent)) }
    }
}

/** The right edge of the pane. A line follows the finger, and the pane gets its width when that is lifted, so that the 3D view changes its size only once. */
@Composable
private fun PaneEdge(wide: Int, onMove: (Float?) -> Unit, onDrop: (Float) -> Unit, onReset: () -> Unit) {
    val c = LocalPalette.current
    val from by rememberUpdatedState(wide)
    val drop by rememberUpdatedState(onDrop)
    val name = tr("Width of the pane")
    Box(Modifier.width(if (paneOpen) 12.dp else STRIP.dp).fillMaxHeight().background(c.bar).semantics { contentDescription = name }.systemGestureExclusion()
        .pointerInput(Unit) {
            var x = 0f
            detectHorizontalDragGestures({ x = from.toFloat(); onMove(x) }, { onMove(null); drop(x) }, { onMove(null) }) { change, by -> change.consume(); x += by.toDp().value; onMove(x) }
        }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) }, Alignment.Center) {
        Spacer(Modifier.align(Alignment.CenterEnd).width(1.dp).fillMaxHeight().background(c.line))
        Spacer(Modifier.size(4.dp, 40.dp).background(c.dim, Rounded))
    }
}
