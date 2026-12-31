package io.github.g4uc.tabcad.kt.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsEndWidth
import androidx.compose.foundation.layout.windowInsetsStartWidth
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.FileWindow
import io.github.g4uc.tabcad.kt.Glass
import io.github.g4uc.tabcad.kt.Kind
import io.github.g4uc.tabcad.kt.Mode
import io.github.g4uc.tabcad.kt.News
import io.github.g4uc.tabcad.kt.Output
import io.github.g4uc.tabcad.kt.Part
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.ToolGroup
import io.github.g4uc.tabcad.kt.ToolTab
import io.github.g4uc.tabcad.kt.Where
import io.github.g4uc.tabcad.kt.StepInfo
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.byName
import io.github.g4uc.tabcad.kt.inside
import io.github.g4uc.tabcad.kt.paneWidth
import io.github.g4uc.tabcad.kt.scaledDensity
import io.github.g4uc.tabcad.kt.tipIn
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.treeStyle
import java.io.File
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import io.github.g4uc.tabcad.kt.Shows
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Space above and below the 3D view, which is a separate Android view underneath. */
const val TOP_HEIGHT = 156
const val BOTTOM_HEIGHT = 46

/** What needs the Activity: file pickers, theme, closing with a question. */
interface Actions {
    fun open()
    fun otherPlace(window: FileWindow)
    fun cloud(window: FileWindow, name: String)
    fun addFont()
    fun pickSvg()
    fun pickPicture()
    fun save(part: Part)
    fun saveAs(part: Part)
    fun export(part: Part, output: Output, quality: Int = 1, name: String = part.name)
    fun share(part: Part, output: Output, quality: Int = 1, name: String = part.name)
    fun sharePicture(file: File)
    val settings: Settings
    fun toggleTheme()
    fun close(part: Part)
    val closing: Part?
    fun closeAnswer(answer: CloseAnswer)
}
enum class CloseAnswer { Save, Discard, Cancel }

@Composable
fun MainScreen(work: Workspace, actions: Actions, palette: Palette) {
    val screen = LocalConfiguration.current // the size of the window can change
    val context = LocalContext.current
    val glass = remember(screen) { Glass.of(context) }
    val pxPerMm = actions.settings.pxPerMm(glass)
    val measured = actions.settings.isMeasured(glass)
    LaunchedEffect(pxPerMm, measured) { work.useGlass(pxPerMm, measured) }
    LaunchedEffect(Texts.language) { work.useLanguage(Texts.language) }
    val density = Density(LocalContext.current.resources.scaledDensity(), LocalDensity.current.fontScale)
    // The bars have a fixed height, so very large text settings are followed only up to here.
    CompositionLocalProvider(LocalPalette provides palette, LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        Row(Modifier.fillMaxSize()) {
            Spacer(Modifier.windowInsetsStartWidth(insets).fillMaxHeight().background(palette.panel))
            Column(Modifier.weight(1f)) {
                Spacer(Modifier.windowInsetsTopHeight(insets).fillMaxWidth().background(palette.bar))
                val focused = work.focused
                // A command that is started in focus mode, from the round menu or a keyboard, needs its window: everything comes back
                val open = listOf(work.form != null, work.scene.sketch != null, work.measuring, work.sectioning, work.bench != null, work.looking)
                val before = remember { arrayOf(open) }
                LaunchedEffect(open) { if (open.indices.any { open[it] && !before[0][it] }) work.focus(false); before[0] = open }
                if (!focused) TopBar(work, actions)
                if (focused) BackHandler { work.focus(false) }
                else if (treeStyle && work.sheet == null && !work.looking && work.picture == null) TreeRibbon(work, actions) else Ribbon(work, actions.settings, actions)
                val pane = if (focused) 0 else paneWidth(LocalContext.current.resources)
                Row(Modifier.weight(1f).fillMaxWidth()) {
                if (pane > 0 && work.sheet == null && work.picture == null) TreePane(work, actions.settings, pane) { SideContent(work, actions, it) }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val sheet = work.sheet
                    if (sheet != null) { DrawingView(work, sheet, actions.settings); return@BoxWithConstraints }
                    work.picture?.let { PictureView(work, it, actions.settings, actions); return@BoxWithConstraints }
                    SketchOverlay(work.scene)
                    PullArrows(work)
                    MeasuredLines(work)
                    SizesOnPart(work)
                    val print = work.print
                    val place = remember { WindowPlace(actions.settings) }
                    val table = maxWidth >= 760.dp && maxHeight >= 480.dp // else the window at the right has a page for it
                    val room = listOf(maxWidth, maxHeight)
                    LaunchedEffect(print, room, focused, print?.tableOpen, print?.resultOpen, place.folded, print?.seen) { // the part goes where no window hides it
                        val roomy = print != null && !focused && maxWidth >= 600.dp
                        if (roomy) work.scene.cover((if (print?.resultOpen == true) 232.dp else 56.dp) / room[0], 0f, if (pane > 0) 0f else (if (place.folded) 52.dp else 278.dp) / room[0], (if (table && print?.tableOpen == true) 238.dp else 60.dp) / room[1]) else work.scene.cover(0f, 0f, 0f, 0f)
                        if (print != null && print.seen && !print.framed) { print.framed = true; work.scene.fit() }
                    }
                    if (print != null) {
                        SideEffect { print.table = table }
                        if (!focused) { if (print.resultOpen) PrintResult(print, Modifier.padding(8.dp)) else SideTab("right", "stress", tr("Show the result"), Modifier.padding(top = 8.dp)) { print.resultOpen = true } }
                        if (table && !focused && !print.tableOpen) SideTab("right", "lay", tr("Show the orientations"), Modifier.align(Alignment.BottomStart).padding(bottom = 64.dp)) { print.tableOpen = true }
                        else if (table && !focused) PrintTable(work, print, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 64.dp).width((maxWidth - (if (pane > 0) 16.dp else 286.dp)).coerceAtMost(720.dp)))
                    } else if (pane == 0 && !focused) Browser(work, Modifier.padding(8.dp), (maxHeight - 300.dp).coerceIn(102.dp, 306.dp))
                    NavigationBar(work, actions, if (pane > 0) Modifier.align(Alignment.TopCenter).padding(top = 8.dp) else Modifier.align(Alignment.BottomCenter).padding(bottom = if (focused) 0.dp else 8.dp))
                    // On a phone on its side only a heading would fit under the cube, so the window goes beside it
                    val tight = pane == 0 && maxWidth >= 600.dp && maxHeight < 420.dp && (work.scene.sketch != null || work.sectioning || work.looking || work.measuring || work.bench != null || work.form != null)
                    val tool = work.scene.sketch?.tool
                    val notice = when {
                        !work.scene.holding -> work.scene.hint
                        tool in STRAIGHT -> tr("Steps of 45°")
                        else -> tr("Selecting several: {0}", inside(work.scene.selection))
                    }
                    if (notice.isNotEmpty() && !focused) Panel(if (tight) Modifier.align(Alignment.TopStart).padding(start = 252.dp, top = 8.dp).widthIn(max = (maxWidth - 686.dp).coerceAtLeast(150.dp)) // between the browser and the cube
                        else Modifier.align(Alignment.TopCenter).padding(top = if (pane > 0) 60.dp else 8.dp)) {
                        LongLabel(notice, Modifier.padding(12.dp, 8.dp), color = if (work.scene.holding) palette.accent else palette.text, bold = work.scene.holding, lines = if (tight) 3 else 1)
                    }
                    if (!focused) CubeAndCommand(work, actions, place, pane > 0, tight) // over the others, because its window can be moved
                    Refused(work, Modifier.align(Alignment.Center))
                    FadingNotice(work, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 64.dp).widthIn(max = 420.dp))
                    if (!focused) FaceTools(work, maxWidth.value, maxHeight.value)
                    AskSize(work)
                    MarkingMenu(work, actions, maxWidth.value, maxHeight.value)
                }
                }
                if (!focused) Timeline(work)
                Spacer(Modifier.windowInsetsBottomHeight(insets).fillMaxWidth().background(palette.panel))
            }
            Spacer(Modifier.windowInsetsEndWidth(insets).fillMaxHeight().background(palette.panel))
        }
        if (work.locked) BackHandler { work.refused++ } // else the gesture at the edge of the screen would leave the app
        ParametersWindow(work)
        ExportWindow(work, actions)
        FilesWindow(work, actions)
        Questions(work, actions)
        val settings = actions.settings
        val version = remember { News.version(context) }
        if (!settings.introduced) { // a first start: nothing is new for somebody who has seen nothing yet
            LaunchedEffect(Unit) { settings.newsOf = version }
            if (work.reopen == null) TutorialWindow(settings) { settings.introduced = true }
        } else if (settings.newsOf != version && work.reopen == null) {
            val news = News.since(settings.newsOf, version)
            if (news.isEmpty()) LaunchedEffect(Unit) { settings.newsOf = version } else NewsWindow(news, settings.newsOf) { settings.newsOf = version }
        }
    }
}

@Composable
private fun TopBar(work: Workspace, actions: Actions) {
    val c = LocalPalette.current
    val part = work.current
    var fileMenu by remember { mutableStateOf(false) }
    var newMenu by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    if (settingsOpen) SettingsWindow(actions.settings, work) { settingsOpen = false }
    Row(Modifier.fillMaxWidth().height(44.dp).background(c.bar).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            IconButton("menu", tr("File"), { fileMenu = true })
            MenuPopup(fileMenu, { fileMenu = false }) {
                fun item(action: () -> Unit) = { fileMenu = false; action() }
                PictureItem(tr("New File"), true, "file", onClick = item(work::newFile))
                PictureItem(tr("Open…"), true, "folder", onClick = item(actions::open))
                MenuLine()
                PictureItem(tr("Save"), part?.canEdit == true, "save", onClick = item { part?.let(actions::save) })
                PictureItem(tr("Save As…"), part?.canEdit == true, "save", onClick = item { part?.let(actions::saveAs) })
                PictureItem(tr("Close"), part != null, "close", onClick = item { part?.let(actions::close) })
                MenuLine()
                PictureItem(tr("Parameters…"), Command.Parameters.enabled(work), "fx", onClick = item { work.parametersOpen = true })
                PictureItem(tr("Settings…"), true, "gear", onClick = item { settingsOpen = true })
            }
        }
        IconButton("save", tr("Save"), { part?.let(actions::save) }, enabled = part?.canEdit == true)
        IconButton("undo", tr("Undo"), work::undo, enabled = Command.Undo.enabled(work))
        IconButton("redo", tr("Redo"), work::redo, enabled = Command.Redo.enabled(work))
        Spacer(Modifier.width(8.dp))
        val tabs = rememberLazyListState()
        LaunchedEffect(part, work.parts.size) { work.parts.indexOf(part).takeIf { it >= 0 }?.let { tabs.animateScrollToItem(it) } }
        Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f, fill = false).fillMaxHeight().padding(top = 6.dp), tabs, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(work.parts, key = { _, p -> p.id }) { _, p -> Tab(p, p === part, { work.select(p) }, { actions.close(p) }) }
            }
            Box { // right after the last tab, as in a web browser; with many tabs it stays at the end of the row
                IconButton("plus", tr("New or open"), { newMenu = true })
                MenuPopup(newMenu, { newMenu = false }) {
                    fun item(action: () -> Unit) = { newMenu = false; action() }
                    PictureItem(tr("New File"), true, "file", onClick = item(work::newFile))
                    PictureItem(tr("Open…"), true, "folder", onClick = item(actions::open))
                    if (work.recent.isNotEmpty()) MenuLine()
                    for (r in work.recent) PictureItem(r.name, true, "block", onClick = item { work.open(r.uri) })
                }
            }
        }
        if (LocalFullScreen.current) ClockAndBattery() // the bar of Android that shows them is hidden
        else IconButton(if (c.dark) "sun" else "moon", if (c.dark) tr("Light theme") else tr("Dark theme"), actions::toggleTheme)
    }
}

@Composable
private fun ClockAndBattery() {
    val c = LocalPalette.current
    val context = LocalContext.current
    fun time() = DateFormat.getTimeFormat(context).format(Date())
    var now by remember { mutableStateOf(time()) }
    var level by remember { mutableIntStateOf(-1) } // in percent
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val news = object : BroadcastReceiver() {
            override fun onReceive(from: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    val most = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
                    level = if (most > 0) intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / most else -1
                    charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
                now = time()
            }
        }
        ContextCompat.registerReceiver(context, news, IntentFilter().apply { for (a in listOf(Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) addAction(a) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(news) }
    }
    Row(Modifier.padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(now)
        if (level >= 0) {
            val color = if (charging) c.accent else if (level <= 15) c.warning else c.text
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = tr("Battery {0} %", level) }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Canvas(Modifier.size(24.dp, 12.dp)) {
                    val line = 1.5.dp.toPx()
                    val wide = size.width - 3.dp.toPx()
                    drawRoundRect(color, Offset(line / 2, line / 2), Size(wide - line, size.height - line), CornerRadius(2.dp.toPx()), Stroke(line))
                    drawRect(color, Offset(wide, size.height * 0.3f), Size(2.dp.toPx(), size.height * 0.4f))
                    drawRect(color, Offset(line * 2, line * 2), Size((wide - line * 4) * level / 100f, size.height - line * 4))
                }
                Label("$level %", size = 12)
            }
        }
    }
}

@Composable
private fun Tab(part: Part, active: Boolean, onSelect: () -> Unit, onClose: () -> Unit) {
    val c = LocalPalette.current
    Box(Modifier.width(IntrinsicTab).fillMaxHeight()) {
        Pressable(onSelect, Modifier.fillMaxSize(), idle = if (active) c.panel else Color.Transparent) {
            Glyph("block", c.dim, c.accent, 16.dp, Modifier.align(Alignment.CenterStart).padding(start = 0.dp).then(Modifier.at(10.dp, 0.dp)))
            Label(part.name + if (part.dirty) " *" else "", Modifier.align(Alignment.CenterStart).padding(start = 32.dp, end = 38.dp), color = if (active) c.text else c.dim)
        }
        if (active) Spacer(Modifier.fillMaxWidth().height(2.dp).background(c.accent))
        IconButton("close", tr("Close {0}", part.name), onClose, Modifier.align(Alignment.CenterEnd), size = 36.dp)
    }
}
private val IntrinsicTab = 170.dp

private const val NARROW = 56 // so that all of the ribbon fits on a screen of 1333 dp

@Composable
private fun Ribbon(work: Workspace, settings: Settings, actions: Actions) {
    val c = LocalPalette.current
    val sketching = work.scene.sketch != null
    val sheet = work.sheet
    val studio = work.studio
    val picture = work.picture
    val special = sketching || sheet != null || work.looking || picture != null
    BoxWithConstraints(Modifier.fillMaxWidth().height(112.dp).background(c.panel)) {
        val finish = if (maxWidth < 600.dp) 72.dp else 104.dp // on an upright phone the tools need the room
        Box(Modifier.at(130.dp, 0.dp).height(28.dp)) { // only says where you are; the large button changes it
            Label(if (sheet != null) tr("DRAWING") else if (picture != null) tr("PICTURE") else if (studio != null) tr("RENDER") else if (work.print != null) tr("3D PRINT") else if (sketching) tr("SKETCH") else if (work.assembling) tr("ASSEMBLE") else tr("SOLID"), Modifier.align(Alignment.Center).padding(horizontal = 4.dp), 12, c.accent, bold = true)
            Spacer(Modifier.align(Alignment.BottomCenter).size(48.dp, 2.dp).background(c.accent))
        }
        ModeButton(work, Modifier.at(8.dp, 30.dp).size(104.dp, 60.dp))
        if (special) {
            val tab = if (sheet != null) ToolTab.Drawing else if (picture != null) ToolTab.Picture else if (studio != null) ToolTab.Render else if (work.print != null) ToolTab.Printing else ToolTab.Sketch
            key(tab) { ModeRibbon(tab, work, settings, actions, Modifier.padding(start = 122.dp, top = 30.dp, end = finish + 18.dp)) } // each one begins at its left end
            val focus = LocalFocusManager.current
            FinishButton(if (sheet != null) tr("Finish Drawing") else if (picture != null) tr("Finish Picture") else if (studio != null) tr("Finish Render") else if (work.print != null) tr("Finish 3D Print") else Command.Finish.title, {
                focus.clearFocus() // what is typed in a field counts
                if (sheet != null) work.closeDrawing() else if (picture != null) work.closePicture() else if (studio != null) work.closeRender() else if (work.print != null) work.closePrint() else work.finishSketch()
            }, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), finish)
        } else ToolRow(Modifier.padding(start = 122.dp, top = 30.dp)) {
            Sections(if (work.assembling) ToolTab.Assemble else ToolTab.Solid, work, settings, actions)
        }
        Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp).background(c.line))
    }
}

/** It says the mode and leads straight to every other one. */
@Composable
private fun ModeButton(work: Workspace, modifier: Modifier) {
    val c = LocalPalette.current
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    val mode = work.mode
    val name = when (mode) { Mode.Design -> tr("DESIGN"); Mode.Assemble -> tr("ASSEMBLE"); Mode.Picture -> tr("PICTURE"); Mode.Drawing -> tr("DRAWING"); Mode.Render -> tr("RENDER"); Mode.Print -> tr("3D PRINT") }
    val narrow = mode == Mode.Assemble
    Box(modifier) {
        Pressable({ focus.clearFocus(); open = true }, Modifier.fillMaxSize(), idle = c.raised, border = c.line) { // what is typed in a field counts
            Row(verticalAlignment = Alignment.CenterVertically) { Label(name, Modifier.weight(1f, false).padding(start = 3.dp), if (narrow) 12 else 14, bold = true, fit = true); Glyph("down", c.dim, c.dim, if (narrow) 14.dp else 18.dp) }
        }
        MenuPopup(open, { open = false }, 64.dp) {
            fun to(next: Mode) { open = false; work.go(next) }
            PictureItem(tr("Design"), true, "extrude", mode == Mode.Design, tr("Sketches and solids")) { to(Mode.Design) }
            if (!treeStyle) PictureItem(tr("Assemble"), true, "joint", mode == Mode.Assemble, tr("Parts and joints")) { to(Mode.Assemble) } // the other layout has a tab for it in Design
            MenuLine()
            for ((next, t) in listOf(Mode.Picture to Command.Picture, Mode.Drawing to Command.Drawing, Mode.Render to Command.Render, Mode.Print to Command.Print)) PictureItem(t.title, next == mode || work.allows(next), t.glyph, mode == next) { to(next) }
            MenuLine()
            PictureItem(Command.Export.title, work.allows(Mode.Render), Command.Export.glyph) { open = false; work.openExport() }
        }
    }
}

@Composable
private fun ModeRibbon(tab: ToolTab, work: Workspace, settings: Settings, actions: Actions, modifier: Modifier) =
    ToolRow(modifier) { Sections(tab, work, settings, actions) }

/** Tools beside each other. Where there are more than fit, an arrow at that end says so and goes there. */
@Composable
fun ToolRow(modifier: Modifier, gap: Dp = 8.dp, edge: Dp = 0.dp, tools: @Composable RowScope.() -> Unit) {
    val c = LocalPalette.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var wide by remember { mutableIntStateOf(0) }
    Box(modifier.onSizeChanged { wide = it.width }) {
        Row(Modifier.horizontalScroll(scroll).padding(horizontal = edge), Arrangement.spacedBy(gap), if (edge > 0.dp) Alignment.CenterVertically else Alignment.Top, tools)
        @Composable fun arrow(glyph: String, hint: String, way: Int, side: Alignment) = Pressable({ scope.launch { scroll.animateScrollTo(scroll.value + way * wide * 7 / 10) } }, Modifier.align(side).size(26.dp, 60.dp), idle = c.panel, border = c.line, hint = hint) { Glyph(glyph, c.text, c.accent, 20.dp) }
        if (scroll.canScrollBackward) arrow("left", tr("Tools before"), -1, Alignment.CenterStart)
        if (scroll.canScrollForward) arrow("right", tr("More tools"), 1, Alignment.CenterEnd)
    }
}

/** The sections of the toolbar with what the user wants to see of them; the rest of each is in a menu at its end. */
@Composable
fun Sections(tab: ToolTab, work: Workspace, settings: Settings, actions: Actions) {
    var first = true
    var closed = false // the section before is a single tool
    for (section in ToolGroup.entries) {
        val tools = settings.shownTools[section] ?: section.first
        if (section.tab == tab && (tools.shown.isNotEmpty() || tools.more.isNotEmpty())) key(section) { // an empty one stands in other sections
            val single = tools.shown.isEmpty()
            if (!first && !(single && closed)) Divider()
            first = false
            closed = single
            if (single) GroupTool(section, tools.more.byName(), work, actions, 60)
            else Group(section.title) {
                if (section.small) SmallTools(tools.shown, work, actions) else for (t in tools.shown) Tool(t, work, actions, when (tab) { ToolTab.Sketch -> 48; ToolTab.Drawing -> 50; ToolTab.Render, ToolTab.Picture -> 54; ToolTab.Printing -> 64; ToolTab.Assemble -> 62; else -> NARROW }, t.brief)
                MoreTools(section, tools.more.byName(), work, actions, 60)
            }
        }
    }
}

/** The menu at the end of a section; [height] in dp */
@Composable
internal fun MoreTools(section: ToolGroup, more: List<Command>, work: Workspace, actions: Actions, height: Int) {
    if (more.isEmpty()) return
    val c = LocalPalette.current
    Box {
        var open by remember { mutableStateOf(false) }
        val lit = more.any { it.lit(work) }
        Pressable({ open = true }, Modifier.size(28.dp, height.dp), lit = lit, hint = tr("More of {0}", section.title), border = if (lit) c.accent else Color.Transparent) { Glyph("down", c.text, c.accent, 18.dp) }
        MenuPopup(open, { open = false }, (height + 2).dp) { for (t in more) PictureItem(t.title, t.enabled(work), t.glyph, picked = t.place == Where.Studio && t.lit(work), tip = t.tipIn(work)) { open = false; t.run(work, actions) } }
    }
}

/** A section whose tools are all in its menu: one tool with the name of the section, in place of a lonely arrow */
@Composable
internal fun GroupTool(section: ToolGroup, more: List<Command>, work: Workspace, actions: Actions, height: Int) {
    val c = LocalPalette.current
    val on = more.any { it.enabled(work) }
    val lit = more.any { it.lit(work) }
    val glyph = (section.commands.firstOrNull { it in more && it != Command.None } ?: more.last()).glyph // the menu may also hold tools of other sections
    Box {
        var open by remember { mutableStateOf(false) }
        Pressable({ open = true }, Modifier.widthIn(min = 62.dp).height(height.dp), lit = lit, hint = tr("More of {0}", section.title), border = if (lit) c.accent else Color.Transparent) {
            Column(Modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(glyph, if (on) c.text else c.off, if (on) c.accent else c.off, 30.dp)
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(section.title.lowercase().replaceFirstChar { it.titlecase() }, size = 12, color = if (on) c.text else c.off)
                    Glyph("down", c.dim, c.accent, 14.dp)
                }
            }
        }
        MenuPopup(open, { open = false }, (height + 2).dp) { for (t in more) PictureItem(t.title, t.enabled(work), t.glyph, picked = t.place == Where.Studio && t.lit(work), tip = t.tipIn(work)) { open = false; t.run(work, actions) } }
    }
}

@Composable
fun Tool(command: Command, work: Workspace, actions: Actions, width: Int, title: String = command.title) =
    if (command.isSwatch) Swatch(title, command.lit(work), command.enabled(work), { command.run(work, actions) }, command.tipIn(work)) { SwatchPicture(command) }
    else RibbonTool(command.glyph, title, { command.run(work, actions) }, command.enabled(work), command.lit(work), width.dp, command.tipIn(work))

@Composable
fun Group(title: String, tools: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { tools() }
        Label(title, Modifier.padding(top = 2.dp), 11, LocalPalette.current.dim)
    }
}

@Composable
private fun BoxScope.CubeAndCommand(work: Workspace, actions: Actions, place: WindowPlace, docked: Boolean, tight: Boolean) {
    val scene = work.scene
    LaunchedEffect(scene.sketch != null, work.sectioning, work.print, work.studio, work.measuring, work.bench != null, work.form) { place.fold(false) } // what is new shows its window
    val wide = LocalConfiguration.current.screenWidthDp >= 600 // not on a phone
    val tall = !docked && wide && scene.sketch == null && !work.measuring && work.form?.kind.let { it == Kind.Move || it == Kind.Insert || it == Kind.Rectangular || it == Kind.Svg || it == Kind.Joint || it == Kind.AsBuilt } // it needs the whole height, so the cube goes beside it
    val beside = tall || tight || !docked && wide && work.print != null // also when it is moved, else the window would change its height under the finger
    Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = if (beside && place.folded) 56.dp else if (beside && !place.away) 302.dp else 8.dp).size(124.dp).pointerInput(Unit) {}) {
        ViewCube(scene, Modifier.align(Alignment.Center))
        IconButton("home", tr("Home view"), work::home, size = 32.dp)
    }
    if (docked) { // the window is in the pane, and what ends it is up here as well
        val form = work.form
        if (scene.sketch != null || form != null) Column(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 140.dp)) {
            IconButton("check", if (form != null) tr("Accept") else tr("Accept the sketch"), { if (form != null) work.confirm() else work.finishSketch() }, size = 48.dp, enabled = form == null || form.ready && !work.preview.failed && work.current?.canEdit == true)
            if (form != null) IconButton("close", tr("Reject"), { work.closeForm() }, size = 48.dp)
        }
    } else SideWindow(place, if (beside) 8.dp else if (work.print != null && !wide) 214.dp else 140.dp, {
        val form = work.form
        if (form != null) {
            IconButton("check", tr("Accept"), { work.confirm() }, size = 44.dp, enabled = form.ready && !work.preview.failed && work.current?.canEdit == true)
            IconButton("close", tr("Reject"), { work.closeForm() }, size = 44.dp)
        }
    }) { SideContent(work, actions, Modifier) }
}

/** The window that belongs to what is being done */
@Composable
private fun SideContent(work: Workspace, actions: Actions, modifier: Modifier) {
    val scene = work.scene
    val studio = work.studio
    val print = work.print
    val settings = actions.settings
        if (scene.sketch != null) SketchPalette(work, actions, modifier.aboveKeyboard())
        else if (work.sectioning) SectionWindow(work, modifier.aboveKeyboard())
        else if (print != null) PrintWindow(work, print, !print.table, modifier.aboveKeyboard())
        else if (studio != null) RenderWindow(work, studio, settings, modifier.aboveKeyboard())
        else if (work.measuring) MeasureWindow(work, modifier)
        else if (work.bench != null) work.bench?.let { BenchWindow(work, it, actions, modifier.aboveKeyboard()) }
        else if (work.form != null) CommandWindow(work, modifier.aboveKeyboard())
}

@Composable
private fun NavigationBar(work: Workspace, actions: Actions, modifier: Modifier) {
    val settings = actions.settings
    val tools = settings.shownTools[ToolGroup.ViewBar] ?: ToolGroup.ViewBar.first
    // As long as nobody has changed the bar, the round menu has no button where the one of the pen opens it. A closed lock is always there.
    val shown = tools.shown.filter { it != Command.RoundMenu || settings.menuButton || tools != ToolGroup.ViewBar.first }.filter { it != Command.Items || treeStyle || tools != ToolGroup.ViewBar.first }.let { if (work.locked && Command.Lock !in it) it + Command.Lock else it }
    if (shown.isEmpty()) return
    Panel(modifier) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp)) {
            for (t in shown) key(t) {
                if (t == Command.Lock) LockButton(work, actions)
                else if (t == Command.Display) DisplayButton(work)
                else if (t == Command.Items) ItemsButton(work)
                else IconButton(t.glyph, if (t == Command.Section) tr("Section view") else t.title, { t.run(work, actions) }, enabled = t.enabled(work), lit = t.lit(work), tip = t.tipIn(work))
            }
        }
    }
}

/** How the part is shown: the icon says it, and the menu has all of them. */
@Composable
private fun DisplayButton(work: Workspace) {
    val scene = work.scene
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(scene.shows.glyph, "${Command.Display.title}: ${scene.shows.title}", { open = true }, enabled = Command.Display.enabled(work))
        MenuPopup(open, { open = false }) { for (s in Shows.entries) PictureItem(s.title, true, s.glyph, picked = s == scene.shows) { open = false; scene.showAs(s) } }
    }
}

/** Shows or hides all planes, axes or sketches at once. */
@Composable
private fun ItemsButton(work: Workspace) {
    val scene = work.scene
    val part = work.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton("items", Command.Items.title, { open = true }, enabled = Command.Items.enabled(work))
        MenuPopup(open, { open = false }) {
            PictureItem(if (scene.originVisible) tr("Hide Origin") else tr("Show Origin"), true, if (scene.originVisible) "eyeoff" else "eye") { open = false; scene.toggleOrigin() }
            @Composable fun all(kind: String, steps: List<StepInfo>, hide: String, show: String) {
                val seen = steps.any { it.visible }
                PictureItem(tr(if (seen) hide else show), steps.isNotEmpty() && part?.canEdit == true && work.sketch == null && work.print == null, if (seen) "eyeoff" else "eye") { open = false; work.showAll(kind, !seen, tr(if (seen) "Hidden" else "Shown")) }
            }
            val steps = part?.steps.orEmpty()
            all("sketch", steps.filter { it.isSketch }, "Hide Sketches", "Show Sketches")
            all("plane", steps.filter { Kind.of(it.kind).let { k -> k != null && k in Kind.OffsetPlane..Kind.TangentPlane } }, "Hide Planes", "Show Planes")
            all("axis", steps.filter { Kind.of(it.kind).let { k -> k == Kind.Axis || k == Kind.CrossAxis || k == Kind.NormalAxis || k == Kind.JointOrigin } }, "Hide Axes", "Show Axes")
        }
    }
}

/** Beside a tapped face: what most often follows, without the way to the tree. */
@Composable
private fun FaceTools(work: Workspace, wide: Float, high: Float) {
    val menu = work.faceMenu ?: return
    val part = work.current ?: return
    val step = part.steps.getOrNull(menu.step) ?: return
    if (menu.part !== part || work.form != null || work.sketch != null || work.bench != null || work.measuring || work.sectioning || work.looking || work.print != null || work.scene.selected != listOf(menu.id)) return
    fun run(action: () -> Unit) = { work.faceMenu = null; action() }
    val size = 5 * 40f + 10f
    val x = (menu.at.x + 24f).coerceIn(4f, maxOf(4f, wide - size - 4f))
    val y = (if (menu.at.y > 116f) menu.at.y - 72f else menu.at.y + 32f).coerceIn(56f, maxOf(56f, high - 112f)) // not under the finger, the view bar or the line of text
    Panel(Modifier.at(x.dp, y.dp)) {
        Row(Modifier.padding(4.dp, 2.dp)) {
            IconButton("edit", tr("Edit Feature…"), run { work.editStep(menu.step) }, enabled = Kind.of(step.kind) != null)
            IconButton("sketch", tr("Edit Sketch"), run { work.editSketch(menu.sketch) }, enabled = menu.sketch >= 0)
            IconButton("eyeoff", tr("Suppress"), run { work.suppress(menu.step, true) }, enabled = menu.step > 0)
            IconButton("plane", tr("Sketch on This Face"), run { work.start(Kind.Sketch) }, enabled = menu.normal != null)
            IconButton("lookat", Command.LookAt.title, run { menu.normal?.let(work.scene::lookOnto) }, enabled = menu.normal != null)
        }
    }
}

/** It tells the window where it is, because that lets only touches of this place through. */
@Composable
private fun LockButton(work: Workspace, actions: Actions) {
    DisposableEffect(Unit) { onDispose { work.lockAt = null } }
    IconButton(if (work.locked) "locked" else "lock", if (work.locked) tr("Unlock touches") else Command.Lock.title, { Command.Lock.run(work, actions) },
        Modifier.onGloballyPositioned { val r = it.boundsInWindow(); work.lockAt = if (r.isEmpty) null else android.graphics.RectF(r.left, r.top, r.right, r.bottom) }, lit = work.locked)
}

/** Says for a moment why a touch did nothing. */
@Composable
private fun Refused(work: Workspace, modifier: Modifier) {
    val times = work.refused
    var told by remember { mutableStateOf(times) }
    if (!work.locked || times == told) return
    LaunchedEffect(times) { delay(1800); told = times }
    Panel(modifier) { LongLabel(tr("Touches are locked. Tap the lock to unlock them."), Modifier.padding(12.dp, 8.dp), bold = true, lines = 2) }
}

@Composable
private fun Questions(work: Workspace, actions: Actions) {
    actions.closing?.let { part ->
        MessageBox(tr("Save changes to {0}?", part.name), { actions.closeAnswer(CloseAnswer.Cancel) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogButton(tr("Save"), { actions.closeAnswer(CloseAnswer.Save) }, primary = true)
                DialogButton(tr("Don't save"), { actions.closeAnswer(CloseAnswer.Discard) })
                DialogButton(tr("Cancel"), { actions.closeAnswer(CloseAnswer.Cancel) })
            }
        }
    }
    work.reopen?.let { answer ->
        MessageBox(tr("TabCAD did not finish opening your last parts. Starting without them loses changes that were not saved."), {}) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogButton(tr("Try again"), { answer.complete(true) }, primary = true)
                DialogButton(tr("Start without them"), { answer.complete(false) })
            }
        }
    }
    work.problem?.let { MessageBox(it, { work.problem = null }) { DialogButton("OK", { work.problem = null }, primary = true) } }
}

/** A resting finger keeps the next point of these in steps of 45° from the one before. */
private val STRAIGHT = listOf(Command.Line, Command.Centerline, Command.Rectangle, Command.Arc, Command.Polygon, Command.Ellipse, Command.Spline, Command.Slot).map { it.tool }
