package io.github.g4uc.tabcad.kt.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.g4uc.tabcad.kt.Accent
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.HomeIcon
import io.github.g4uc.tabcad.kt.InputChoice
import io.github.g4uc.tabcad.kt.Language
import io.github.g4uc.tabcad.kt.Look
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.Strong
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.ToolGroup
import io.github.g4uc.tabcad.kt.ToolTab
import io.github.g4uc.tabcad.kt.Tools
import io.github.g4uc.tabcad.kt.News
import io.github.g4uc.tabcad.kt.Updates
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.byName
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace
import io.github.g4uc.tabcad.kt.treeStyle
import java.net.ConnectException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Page(private val usual: String) { General("General"), Theme("Theme"), Input("Input"), Toolbar("Toolbar"), Tutorial("Tutorial"); val title get() = tr(usual) }

/** What was changed on the pages Theme, Input and Toolbar counts only after its button is pressed. */
@Composable
fun SettingsWindow(settings: Settings, work: Workspace, onClose: () -> Unit) {
    val c = LocalPalette.current
    val shape = RoundedCornerShape(6.dp)
    val before = remember { settings.look }
    var page by rememberSaveable { mutableStateOf(Page.General) }
    var look by remember(settings.look) { mutableStateOf(settings.look) }
    var input by remember(settings.input) { mutableStateOf(settings.input) }
    var tools by remember(settings.tools) { mutableStateOf(settings.tools) }
    var treeTools by remember(settings.treeTools) { mutableStateOf(settings.treeTools) }
    var tab by remember(treeStyle) { mutableStateOf(ToolTab.now(work, treeStyle)) } // the toolbar that is on the screen comes first
    fun keepTools() { if (tools != settings.tools) settings.tools = tools; if (treeTools != settings.treeTools) settings.treeTools = treeTools }
    var leaving by remember { mutableStateOf(false) }
    val dark = if (look.theme.isEmpty()) isSystemInDarkTheme() else look.theme == "dark"
    // Also the colours of the style that is not shown now have to be fine before they are kept
    val problem = (if (look.contrast) look.strong(dark).problem(dark)?.let { tr(it) } else null)
        ?: listOf(true, false).firstNotNullOfOrNull { d -> look.strong(d).takeIf { it != settings.look.strong(d) }?.problem(d)?.let { "${tr(if (d) "High contrast, Black" else "High contrast, White")}: ${tr(it)}" } }
    val changed = listOfNotNull(Page.Theme.takeIf { look != settings.look }, Page.Input.takeIf { input != settings.input }, Page.Toolbar.takeIf { tools != settings.tools || treeTools != settings.treeTools })
    fun close() { if (changed.isEmpty()) onClose() else leaving = true }
    ScaledDialog(::close, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(12.dp).widthIn(max = 600.dp).heightIn(max = 720.dp).background(c.panel, shape).border(1.dp, c.line, shape)) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("Settings"), Modifier.weight(1f), 17, bold = true)
                IconButton("close", tr("Close settings"), ::close)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                for (p in Page.entries) Pressable({ page = p; leaving = false }, Modifier.weight(1f).height(40.dp), hint = tr("{0} settings", p.title)) {
                    Label(if (p in changed) "${p.title} *" else p.title, size = 14, color = if (p == page) c.accent else c.text, bold = p == page)
                    if (p == page) Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(c.accent))
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            key(page) {
                val scroll = rememberScrollState()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp)) {
                    when (page) {
                        Page.General -> General(settings, work)
                        Page.Theme -> ThemePage(look, dark) { look = it }
                        Page.Input -> InputPage(settings, input) { input = it }
                        Page.Toolbar -> if (treeStyle) ToolbarPage(treeTools, tab, { tab = it }, scroll) { treeTools = it } else ToolbarPage(tools, tab, { tab = it }, scroll) { tools = it }
                        Page.Tutorial -> TutorialPage(settings)
                    }
                }
            }
            if (leaving) Bar(tr("Some changes were not saved")) {
                DialogButton(tr("Discard"), onClose)
                DialogButton(tr("Save"), { if (look != settings.look) settings.look = look; settings.input = input; keepTools(); onClose() }, primary = true, enabled = problem == null)
            } else when (page) {
                Page.General, Page.Tutorial -> Unit
                // The first press gives up what is not applied yet, the next one also what this window has applied: a size that is too large can be taken back
                Page.Theme -> Bar(problem ?: "", problem != null) {
                    DialogButton(tr("Revert"), { if (look != settings.look) look = settings.look else settings.look = before }, enabled = look != settings.look || settings.look != before)
                    DialogButton(tr("Apply"), { settings.look = look }, primary = true, enabled = look != settings.look && problem == null)
                }
                Page.Input -> Bar("") {
                    DialogButton(tr("Revert"), { input = settings.input }, enabled = Page.Input in changed)
                    DialogButton(tr("Apply"), { settings.input = input }, primary = true, enabled = Page.Input in changed)
                }
                Page.Toolbar -> Bar("") {
                    DialogButton(tr("Revert"), { tools = settings.tools; treeTools = settings.treeTools }, enabled = Page.Toolbar in changed)
                    DialogButton(tr("Save Changes"), ::keepTools, primary = true, enabled = Page.Toolbar in changed)
                }
            }
        }
    }
}

@Composable
private fun Bar(text: String, wrong: Boolean = false, buttons: @Composable () -> Unit) {
    val c = LocalPalette.current
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(text, Modifier.weight(1f), 13, if (wrong) c.warning else c.text, lines = 3)
        buttons()
    }
}

@Composable
private fun General(settings: Settings, work: Workspace) {
    val c = LocalPalette.current
    Title(tr("LANGUAGE"))
    var choosing by remember { mutableStateOf(false) }
    val languages = listOf("" to tr("Same as device ({0})", Texts.ofDevice.title)) + Language.entries.map { it.code to it.title }
    Box {
        val now = languages.firstOrNull { it.first == settings.language } ?: languages[0]
        Pressable({ choosing = true }, Modifier.widthIn(max = 340.dp).fillMaxWidth().height(40.dp), idle = c.raised, border = if (choosing) c.accent else c.line, hint = "${tr("Language")}: ${now.second}") {
            Label(now.second, Modifier.align(Alignment.CenterStart).padding(start = 12.dp, end = 34.dp))
            Glyph("down", c.dim, c.dim, 18.dp, Modifier.align(Alignment.CenterEnd).padding(end = 8.dp))
        }
        MenuPopup(choosing, { choosing = false }) { for ((code, name) in languages) PictureItem(name, true, null, code == settings.language) { choosing = false; settings.language = code } }
    }
    Label(tr("Names of the tools follow the layout that you choose in Theme. Your files are the same in every language."), Modifier.padding(top = 4.dp), 12, c.dim, lines = 4)
    Title(tr("FILES"))
    Switcher(tr("Autosave after"), Settings.AUTOSAVE_MINUTES.map { it to if (it == 0) tr("Off") else tr("{0} min", it) }, settings.autosave) { settings.autosave = it; work.autosaveChanged() }
    Label(tr("Saves changes to the part's file. Parts that have no file yet are kept by the automatic backup."), Modifier.padding(top = 4.dp), 12, c.dim, lines = 3)
    Title(tr("SCREEN"))
    Label(tr("Calibration"), size = 14)
    Label("$CALIBRATE ${tr("If it matches already, press Save.")}", Modifier.padding(top = 2.dp, bottom = 8.dp), 12, c.dim, lines = 7)
    Calibration(settings, saves = true)
    val context = LocalContext.current
    val version = remember { News.version(context) }
    Title(tr("ABOUT"))
    Label(tr("TabCAD, version {0}", version), Modifier.padding(top = 4.dp), 13)
    UpdateRow(version)
}

@Composable
private fun UpdateRow(version: String) {
    val c = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var newer by remember { mutableStateOf(false) }
    var text by remember(Texts.language) { mutableStateOf(tr("Asks GitHub for the newest version. Only this needs the internet.")) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        DialogButton(if (busy) tr("Checking…") else tr("Check for Updates"), {
            busy = true
            scope.launch {
                val found = withContext(Dispatchers.IO) { runCatching { Updates.newest() } }
                busy = false
                newer = found.getOrNull()?.let { Updates.isNewer(it, version) } == true
                text = found.fold({ if (newer) tr("Version {0} is out.", it) else tr("This is the newest version.") }, { if (it is UnknownHostException || it is ConnectException) tr("No internet connection.") else tr("GitHub does not answer. Try it later.") })
                trace("updates $text")
            }
        }, enabled = !busy)
        if (newer) DialogButton(tr("Open the Page"), { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.PAGE))) }.onFailure { text = tr("There is no browser here. The page is {0}", Updates.PAGE) } }, primary = true)
        Label(text, Modifier.weight(1f), 12, if (newer) c.accent else c.dim, lines = 3)
    }
}

private const val STRONG = "contrast" // a choice of the window only, it is stored apart from the theme

@Composable
private fun ThemePage(look: Look, dark: Boolean, onChange: (Look) -> Unit) {
    val c = LocalPalette.current
    Title(tr("STYLE"))
    Switcher(tr("Theme"), listOf("" to tr("System"), "light" to tr("Light§theme"), "dark" to tr("Dark§theme"), STRONG to tr("High contrast")), if (look.contrast) STRONG else look.theme) {
        onChange(if (it != STRONG) look.copy(theme = it, contrast = false) else if (look.contrast) look else look.copy(theme = "dark", contrast = true)) // black at first
    }
    if (look.contrast) {
        Switcher(tr("Contrast style"), listOf("dark" to tr("Black"), "light" to tr("White"), "" to tr("Like the system")), look.theme) { onChange(look.copy(theme = it)) }
        Label(tr("Strong colours and thicker lines. Black is really black, which suits OLED displays."), size = 12, color = c.dim, lines = 2)
        OwnColors(look.strong(dark), dark) { onChange(look.with(it, dark)) }
    } else {
        Swatches(tr("Secondary colour"), look.ownAccent ?: look.accent.view, look.ownAccent == null) { rgb, preset -> onChange(if (preset != null) look.copy(accent = preset, ownAccent = null) else look.copy(ownAccent = rgb)) }
        Label(tr("For what is selected or switched on. What cannot be done always gets another colour."), size = 12, color = c.dim, lines = 2)
    }
    Sample(paletteFor(dark, look))
    Switch(tr("Infinite grid"), tr("The grid has no border and follows the zoom"), look.endlessGrid) { onChange(look.copy(endlessGrid = it)) }

    Title(tr("LAYOUT"))
    Switcher(tr("Screen"), listOf(false to tr("Windowed"), true to tr("Fullscreen")), look.fullScreen) { onChange(look.copy(fullScreen = it)) }
    Label(tr("Fullscreen hides the bars of Android. The time and the battery are at the top right. Swipe from the edge of the screen to see the bars for a moment."), size = 12, color = c.dim, lines = 4)
    Switcher(tr("Steps of the part"), listOf(false to tr("Timeline"), true to tr("Feature tree")), look.tree) { onChange(look.copy(tree = it)) }
    Label(if (look.tree) tr("The steps and the window of a command are at the left, and commands are called Extruded Boss/Base, Extruded Cut or Smart Dimension. Your parts stay the same.")
        else tr("The steps are in a row at the bottom, the window of a command is at the right."), size = 12, color = c.dim, lines = 3)

    Title(tr("SIZE"))
    val screen = LocalConfiguration.current
    val usual = Math.round(Look.usualScale(screen) * 20) * 5
    val most = Math.round(Look.largestScale(screen) * 100) / 5 * 5
    val least = Math.round(Look.SMALLEST * 100)
    val now = if (look.scale > 0) Math.round(look.scale * 100) else usual
    fun size(percent: Int) = onChange(look.copy(scale = percent.coerceIn(least, most) / 100f))
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Label(tr("Interface scale"), Modifier.weight(1f), 14)
        IconButton("minus", tr("Smaller interface"), { size(now - 5) }, enabled = now > least)
        Label(if (look.scale > 0) "$now %" else tr("Automatic"), Modifier.width(78.dp), 14, bold = true, align = TextAlign.Center, fit = true)
        IconButton("plus", tr("Larger interface"), { size(now + 5) }, enabled = now < most)
        DialogButton(tr("Automatic"), { onChange(look.copy(scale = 0f)) }, enabled = look.scale > 0)
    }
    Label(tr("Icons, texts, windows and bars. The part itself keeps its size. If it gets too large, press Revert."), size = 12, color = c.dim, lines = 2)

    Title(tr("ICON"))
    Swatches(tr("Icon on the home screen"), look.icon, Accent.entries.any { it.view == look.icon }) { rgb, _ -> onChange(look.copy(icon = rgb)) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val icon = HomeIcon.of(look.icon)
        Box(Modifier.size(72.dp).background(Color(0xFF0B1018), RoundedCornerShape(18.dp)), Alignment.Center) { Image(painterResource(icon.picture), tr("Icon {0}", tr(icon.name)), Modifier.requiredSize(104.dp)) }
        Label(tr("Android only allows icons that come with the app, so it gets the nearest one of 25. Your part stays open when it changes."), Modifier.weight(1f), 12, c.dim, lines = 4)
    }
    Label(tr("Some home screens then need the icon to be put there again."), size = 12, color = c.dim, lines = 2)
}

/** Colours to choose from, and one of the user's own from the wheel or its hex code; [onChange] gets the preset too when it is one. */
@Composable
private fun Swatches(name: String, now: Int, isPreset: Boolean, onChange: (Int, Accent?) -> Unit) {
    val c = LocalPalette.current
    var mixing by remember { mutableStateOf(false) }
    val preset = if (isPreset) Accent.entries.firstOrNull { it.view == now } else null
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f), 14)
        Label(preset?.name?.let { tr(it) } ?: "#%06X".format(now), size = 13, color = c.dim)
        Pressable({ mixing = !mixing }, Modifier.height(36.dp), lit = mixing || preset == null, border = c.line, hint = tr("{0} own", name)) {
            Row(Modifier.padding(horizontal = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Spacer(Modifier.size(18.dp).background(solid(now), CircleShape).border(1.dp, c.text, CircleShape))
                Label(tr("Own colour"))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceBetween) {
        for (a in Accent.entries) Pressable({ mixing = false; onChange(a.view, a) }, Modifier.size(44.dp), lit = a == preset, hint = "$name ${tr(a.name)}") {
            Spacer(Modifier.size(28.dp).background(solid(a.view), CircleShape).border(if (a == preset) 3.dp else 1.dp, if (a == preset) c.text else c.line, CircleShape))
        }
    }
    if (mixing) ColorMixer(now, true) { onChange(it, null) }
}

/** The four colours that High contrast is made of */
@Composable
private fun OwnColors(own: Strong, dark: Boolean, onChange: (Strong) -> Unit) {
    val c = LocalPalette.current
    var mixing by remember(dark) { mutableStateOf(-1) }
    Label(tr(if (dark) "Own colours for the dark style" else "Own colours for the light style"), Modifier.padding(top = 6.dp), 14)
    val kinds = listOf(Triple(tr("Background"), own.backOf(dark), own.back), Triple(tr("Lines and text"), own.inkOf(dark), own.ink), Triple(tr("Selected"), own.accentOf(dark), own.accent), Triple(tr("Error"), own.errorOf(dark), own.error))
    fun with(i: Int, rgb: Int?) = when (i) { 0 -> own.copy(back = rgb); 1 -> own.copy(ink = rgb); 2 -> own.copy(accent = rgb); else -> own.copy(error = rgb) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        kinds.forEachIndexed { i, (name, shown, _) ->
            Pressable({ mixing = if (mixing == i) -1 else i }, Modifier.weight(1f).height(58.dp), lit = mixing == i, border = c.line, hint = tr("{0} colour", name)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.size(24.dp).background(solid(shown), CircleShape).border(1.dp, c.text, CircleShape))
                    Label(name, Modifier.padding(top = 4.dp), 12)
                }
            }
        }
    }
    if (mixing >= 0) key(mixing) {
        ColorMixer(kinds[mixing].second, true) { onChange(with(mixing, it)) }
        DialogButton(tr("Usual colour"), { onChange(with(mixing, null)) }, enabled = kinds[mixing].third != null)
    }
}

/** What an ordinary, a selected and a wrong line will look like */
@Composable
private fun Sample(p: Palette) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(p.panel, Rounded).border(1.dp, p.line, Rounded).padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        for ((name, color, halo) in listOf(Triple(tr("Line"), p.text, null), Triple(tr("Selected"), p.selected, p.halo), Triple(tr("Error"), p.warning, null))) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(12.dp).background(halo ?: Color.Transparent, CircleShape), Alignment.Center) { Spacer(Modifier.fillMaxWidth().padding(horizontal = 3.dp).height(if (halo == null && color == p.text) 2.dp else 4.dp).background(color)) }
            Label(name, Modifier.padding(top = 4.dp), 12, p.text)
        }
        Box(Modifier.size(84.dp, 32.dp).background(p.accent, Rounded), Alignment.Center) { Label(tr("Button"), color = p.onAccent) }
    }
}

@Composable
private fun InputPage(settings: Settings, input: InputChoice, onChange: (InputChoice) -> Unit) {
    val c = LocalPalette.current
    Title(tr("PEN"))
    Switch(tr("Pen mode"), tr("On: the pen draws and its button opens the menu, fingers move the view and select only faces. Off: one finger draws in sketches, two move the view, and the menu has its own button at the bottom."), input.penMode) { onChange(input.copy(penMode = it)) }
    Label(tr("Pen in use: {0}", settings.pen?.about ?: tr("none yet")), Modifier.padding(bottom = 4.dp), 12, c.dim, lines = 2)
    Switcher(tr("Pen hand"), listOf(true to tr("Left§hand"), false to tr("Right§hand")), input.leftHanded) { onChange(input.copy(leftHanded = it)) }
    Label(tr(if (input.leftHanded) "To select several with the pen, hold a finger on the screen to the right of it." else "To select several with the pen, hold a finger on the screen to the left of it."), Modifier.padding(top = 4.dp), 12, c.dim, lines = 2)
    Title(tr("MENU"))
    var sketch by remember { mutableStateOf(false) }
    Switcher(tr("Menu for"), listOf(false to tr("Solid"), true to tr("Sketch")), sketch) { sketch = it }
    Label(tr("Tap a place to choose its command."), size = 12, color = c.dim)
    val menu = if (sketch) input.sketchMenu else input.menu
    val first = if (sketch) Settings.DEFAULT_SKETCH_MENU else Settings.DEFAULT_MENU
    fun change(to: List<Command>) = onChange(if (sketch) input.copy(sketchMenu = to) else input.copy(menu = to))
    key(sketch) { MenuEditor(menu, Command.entries.filter { it.fits(sketch) && it != Command.Centerline && (it != Command.Cut || treeStyle) }.byName(), ::change) }
    Box(Modifier.fillMaxWidth()) { DialogButton(tr("Reset menu"), { change(first) }, Modifier.align(Alignment.CenterEnd), enabled = menu != first) }
}

@Composable
private fun ToolbarPage(tools: Map<ToolGroup, Tools>, tab: ToolTab, onTab: (ToolTab) -> Unit, scroll: ScrollState, onChange: (Map<ToolGroup, Tools>) -> Unit) {
    val c = LocalPalette.current
    Label(tr("Toolbar of"), Modifier.padding(top = 10.dp, bottom = 6.dp), 14)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Row(Modifier.background(c.raised, Rounded).border(1.dp, c.line, Rounded)) {
            for (t in ToolTab.of(treeStyle)) Pressable({ onTab(t) }, Modifier.widthIn(min = 48.dp).height(36.dp), idle = if (t == tab) c.accent else c.raised, hint = tr("Toolbar of {0}", t.title)) {
                Label(t.title, Modifier.padding(horizontal = 11.dp), color = if (t == tab) c.onAccent else c.text, bold = t == tab)
            }
        }
    }
    Label(tr(if (treeStyle) "This is for the layout Feature tree. The layout Timeline keeps toolbars of its own; you choose the layout in Theme." else "This is for the layout Timeline. The layout Feature tree keeps toolbars of its own; you choose the layout in Theme."), Modifier.padding(top = 8.dp), 12, c.dim, lines = 3)
    key(tab) { ToolbarEditor(tools, tab, scroll, onChange) }
    val usual = ToolGroup.entries.filter { it.tab == tab }.associateWith { it.first }
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { DialogButton(tr("Reset toolbar"), { onChange(tools + usual) }, Modifier.align(Alignment.CenterEnd), enabled = (tools + usual) != tools) }
}

@Composable
private fun Title(text: String) = Label(text, Modifier.padding(top = 18.dp, bottom = 4.dp), 11, LocalPalette.current.accent, bold = true)

@Composable
private fun Switch(name: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalPalette.current
    Pressable({ onChange(!on) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = tr(if (on) "{0} on" else "{0} off", name) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Label(name, size = 14)
                Label(about, size = 12, color = c.dim, lines = 3)
            }
            Box(Modifier.size(44.dp, 24.dp).background(if (on) c.accent else c.raised, CircleShape).border(1.dp, if (on) c.accent else c.dim, CircleShape)) {
                Spacer(Modifier.align(Alignment.CenterStart).offset(if (on) 23.dp else 3.dp).size(18.dp).background(if (on) c.onAccent else c.dim, CircleShape))
            }
        }
    }
}

@Composable
internal fun <T> Switcher(name: String, options: List<Pair<T, String>>, now: T, onChange: (T) -> Unit) {
    val c = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f).padding(end = 6.dp), 14, lines = 2)
        Row(Modifier.background(c.raised, Rounded).border(1.dp, c.line, Rounded)) {
            for ((value, text) in options) {
                val lit = value == now
                Pressable({ onChange(value) }, Modifier.widthIn(min = 48.dp).height(36.dp), idle = if (lit) c.accent else c.raised) {
                    Label(text, Modifier.padding(horizontal = 9.dp), color = if (lit) c.onAccent else c.text, bold = lit)
                }
            }
        }
    }
}

/** The commands of the marking menu with their names, every place can be tapped. */
@Composable
private fun MenuEditor(menu: List<Command>, options: List<Command>, onChange: (List<Command>) -> Unit) {
    val c = LocalPalette.current
    var choosing by remember { mutableStateOf(-1) }
    Box(Modifier.fillMaxWidth().height(190.dp), Alignment.Center) {
        Spacer(Modifier.size(28.dp).border(2.dp, c.accent, CircleShape))
        menu.forEachIndexed { i, command ->
            val (x, y) = MENU_PLACES[i]
            Box(Modifier.offset(x.dp, y.dp)) {
                Pressable({ choosing = i }, Modifier.size(96.dp, 48.dp), idle = c.raised, border = if (command == Command.None) c.off else c.line, lit = choosing == i) {
                    Column(Modifier.padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (command != Command.None) Glyph(command.glyph, c.text, c.accent, 22.dp)
                        Label(if (treeStyle) command.brief else command.title, size = 11, color = if (command == Command.None) c.off else c.text, align = TextAlign.Center, fit = true)
                    }
                }
                MenuPopup(choosing == i, { choosing = -1 }) {
                    for (option in options) PictureItem(option.title, true, option.glyph.ifEmpty { null }, option == command) {
                        onChange(menu.toMutableList().also { it[i] = option })
                        choosing = -1
                    }
                }
            }
        }
    }
}
