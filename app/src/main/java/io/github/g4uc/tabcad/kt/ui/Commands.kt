package io.github.g4uc.tabcad.kt.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.g4uc.tabcad.kt.Choice
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.Form
import io.github.g4uc.tabcad.kt.Format
import io.github.g4uc.tabcad.kt.Kind
import io.github.g4uc.tabcad.kt.Limit
import io.github.g4uc.tabcad.kt.Role
import io.github.g4uc.tabcad.kt.Scene3D
import io.github.g4uc.tabcad.kt.Size
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.inside
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.treeLabel
import io.github.g4uc.tabcad.kt.treeNote
import io.github.g4uc.tabcad.kt.treePlane
import io.github.g4uc.tabcad.kt.treeRole
import io.github.g4uc.tabcad.kt.treeStyle
import io.github.g4uc.tabcad.kt.treeWord
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val LABEL get() = if (treeStyle) 88.dp else 76.dp

/** Command window like Fusion's: selections, values, OK and Cancel. The fields come from [Kind]. */
@Composable
fun CommandWindow(work: Workspace, modifier: Modifier) {
    val form = work.form ?: return
    key(form) {
        val c = LocalPalette.current
        val focus = LocalFocusManager.current
        val preview = work.preview
        val spec = form.spec()
        val cancel: () -> Unit = { focus.clearFocus(); work.closeForm() }
        val ok: () -> Unit = { focus.clearFocus(); work.confirm() }
        LaunchedEffect(spec) { work.showPreview() }
        val scroll = rememberScrollState()
        // What is wrong, and the button that helps, stand below the values and must be seen
        LaunchedEffect(preview.failed) { if (preview.failed) snapshotFlow { scroll.maxValue }.collect { if (it != Int.MAX_VALUE) scroll.animateScrollTo(it) } }
        BackHandler(onBack = cancel)
        Panel(modifier.width(286.dp)) {
            Heading(if (form.kind == Kind.Sketch && form.step < 0) tr(if (treeStyle) "SKETCH" else "CREATE SKETCH") else if (form.step >= 0) tr("EDIT {0}", form.title.uppercase()) else form.title.uppercase(), if (treeStyle) ok else null, form.ready && !preview.failed && work.current?.canEdit == true, cancel)
            Column(Modifier.weight(1f, false).verticalScroll(scroll)) {
                for (role in form.roles) PickRow(work, form, role)
                for (field in form.kind.fields) {
                    if (!field.shown(form.values)) continue
                    val text = form.values[field.key] ?: field.first
                    if (field is Size) ValueRow(field, text, work.current?.parameters.orEmpty().map { it.name }, form.results[field.key], preview.failed && field.key == form.kind.limit && (form.kind != Kind.Extrude || preview.largest != null), ok) { form.values[field.key] = it }
                    else if (field is Choice) ChoiceRow(field, text, field.named(form.values)) { form.values[field.key] = it; work.rolesChanged() }
                }
                val note = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)
                val largest = preview.largest
                when {
                    preview.failed -> Label(preview.error.orEmpty(), note, 12, c.warning, lines = 4)
                    form.kind == Kind.Sketch && form.step < 0 -> Label(tr("Set the offset first when the sketch should lie above the plane."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Move -> Label(tr("Pull an arrow or enter the distances. A face stands for its whole body."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Svg -> Label(tr("Pull the arrows or enter the numbers. The browser keeps it as an SVG, so all this can be changed later."), note, 11, c.dim, lines = 4)
                    form.kind == Kind.Insert -> Label(treeNote(tr("Pull an arrow, or press OK and use Joint or Align to put it in its place.")), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Align -> Label(tr("Flat faces go against each other, round faces and edges into one line. A component moves as a whole."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Rectangular && form.picks["axis2"].isNullOrEmpty() -> Label(tr("Direction 2 is square to the first one unless you select another."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Split -> Label(tr("A line of a sketch cuts straight through, upright on its sketch."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Thread && form.values["groove"] == "own" -> Label(tr("The width of the groove in the bolt, at the top; it gets as deep as fits it. The same numbers in a hole make the nut for it."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Thread -> Label(tr("Standard fits ordinary bolts and nuts. For printing use a clearance of 0.1 to 0.2 mm."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Hole && form.values["type"] == "tap" -> Label(tr("On a face it starts in the middle: pull the arrows to its place. Round edges and circles of a sketch give their centers."), note, 11, c.dim, lines = 4)
                    form.kind == Kind.Hole -> Label(tr("For metric screws by ISO. On a face it starts in the middle: pull the arrows to its place. Round edges and circles of a sketch give their centers."), note, 11, c.dim, lines = 5)
                    form.kind == Kind.Extrude && form.values["extent"] == "until" -> Label(tr("It ends at that surface, also when the part changes later."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Canvas -> Label(tr("Choose a plane, then pull the arrows or enter the numbers. The picture is only for looking and drawing after it."), note, 11, c.dim, lines = 4)
                    form.kind == Kind.OffsetPlane -> Label(tr("Pull the arrow or enter the distance."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.AnglePlane -> Label(tr("The angle is measured from level, or from the plane that you select."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Midplane -> Label(tr("Halfway between two parallel planes, or between two sides of a corner."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.LinesPlane -> Label(tr("Two lines that are parallel or cross each other."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.TangentPlane -> Label(tr("The angle turns the plane around the cylinder."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Axis -> Label(tr("A round face or a circle gives the axis through its center."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.CrossAxis -> Label(tr("The line where both planes meet."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.NormalAxis -> Label(tr("It stands on the middle of the face."), note, 11, c.dim, lines = 2)
                    form.kind == Kind.Joint -> Label(tr("Both places meet, and the part can move there as the type allows. What is joined to it goes along."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.AsBuilt -> Label(tr("The parts stay where they are. The first place is the center of the motion."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.RigidGroup -> Label(tr("These parts keep their places to each other. When the first one moves, the others follow."), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Ground -> Label(treeNote(tr("A grounded part stays where it is: no joint, Align or Move takes it away.")), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Contact -> Label(treeNote(tr("When a joint is driven, these parts stop where they touch.")), note, 11, c.dim, lines = 3)
                    form.kind == Kind.JointOrigin -> Label(treeNote(tr("A place for joints that is not in the middle of a face. It goes with its part.")), note, 11, c.dim, lines = 3)
                    form.kind == Kind.Loft && form.active?.adds == true -> Label(tr("Tap the sections one after the other."), note, 11, c.dim, lines = 2)
                    form.kind.roles.isNotEmpty() -> Label(tr("Hold a finger on the screen to select more."), note, 11, c.dim, lines = 2)
                }
                if (preview.failed && preview.searching) Label(tr("Looking for the largest value…"), note, 11, c.dim)
                if (preview.failed && largest != null) DialogButton(tr("Use the largest: {0}", Texts.typed("${Limit.shown(largest)} ${if (form.kind == Kind.Extrude) "°" else "mm"}")), { form.kind.limit?.let { form.values[it] = Limit.text(largest) } }, note.fillMaxWidth())
            }
            if (treeStyle) Spacer(Modifier.height(12.dp)) else Row(Modifier.align(Alignment.End).padding(12.dp), Arrangement.spacedBy(8.dp)) {
                DialogButton(if (work.current?.busy == true) tr("Working…") else "OK", ok, primary = true, enabled = form.ready && !preview.failed && work.current?.canEdit == true)
                DialogButton(tr("Cancel"), cancel)
            }
        }
    }
}

/** With [ok] the two buttons that end the command are up here, too. */
@Composable
fun Heading(title: String, ok: (() -> Unit)? = null, ready: Boolean = true, cancel: () -> Unit = {}) {
    val c = LocalPalette.current
    val place = LocalWindowPlace.current
    Box(Modifier.fillMaxWidth().height(if (ok != null) 40.dp else 32.dp).background(c.bar, Rounded).movesWindow(place), Alignment.CenterStart) {
        Label(title, Modifier.padding(start = 12.dp, end = (if (ok != null) 80.dp else 0.dp) + (if (place == null) 0.dp else if (ok == null || place.moved) 64.dp else 32.dp)), 12, bold = true, fit = true)
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (ok != null) {
                IconButton("check", "OK", ok, enabled = ready)
                IconButton("close", tr("Cancel"), cancel)
            }
            if (place != null) {
                if (place.moved) IconButton("dock", tr("Put the window back"), { place.settle(Offset.Zero) }, size = 32.dp)
                else if (ok == null) Glyph("grip", c.dim, c.dim, 18.dp, Modifier.padding(horizontal = 7.dp))
                IconButton("right", tr("Hide the window"), { place.fold(true) }, size = 32.dp)
            }
        }
    }
}

/** What is picked for one field. A tap on it makes the next picks go there. */
@Composable
private fun PickRow(work: Workspace, form: Form, role: Role) {
    val c = LocalPalette.current
    val picks = form.picks[role.key].orEmpty()
    val active = form.active === role
    val name = role.fixed.firstOrNull { it.first == picks.firstOrNull() }?.let { treePlane(it.first, it.second) }
    val text = when {
        picks.isEmpty() -> tr(if (active) role.prompt else "Select")
        name != null -> if (role.fixed.first().first.startsWith("a")) tr("{0} axis", name) else tr("{0} plane", name)
        else -> Form.ids(picks).let { if (it.size == picks.size) Scene3D.describe(it) else tr("{0} selected, {1} missing", picks.size, picks.size - it.size) }
    }
    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(treeRole(form.kind, role), Modifier.width(LABEL), fit = true)
        Pressable({ work.use(role) }, Modifier.weight(1f).height(34.dp), idle = if (picks.isEmpty()) c.raised else c.hover, border = if (active) c.accent else c.line, hint = "${treeRole(form.kind, role)}: $text") { Label(text, Modifier.padding(horizontal = 6.dp), 12, lines = 2, align = TextAlign.Center, fit = true) }
    }
    if (role.fixed.isNotEmpty()) Row(Modifier.padding(start = 12.dp + LABEL, end = 12.dp, top = 6.dp), Arrangement.spacedBy(6.dp)) {
        for ((id, title) in role.fixed.map { it.first to treePlane(it.first, it.second) }) Pressable({ work.pickFixed(role, id) }, Modifier.weight(1f).height(34.dp), idle = c.raised, lit = picks.firstOrNull() == id, border = c.line, hint = if (role.fixed.first().first.startsWith("a")) (if (role.optional) "${tr(role.label)}: ${tr("{0} axis", title)}" else tr("{0} axis", title)) else tr("{0} plane", title)) { Label(title, bold = true) }
    }
}

@Composable
internal fun ChoiceRow(field: Choice, now: String, options: List<Pair<String, String>> = field.options, onChange: (String) -> Unit) {
    val c = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(treeNote(treeWord(field, field.label)), Modifier.width(LABEL), fit = true)
        Box(Modifier.weight(1f)) {
            val title = options.firstOrNull { it.first == now }?.second?.let { treeWord(field, it) } ?: if (field.key == "pitch") Texts.typed("$now mm") else now
            Pressable({ open = true }, Modifier.fillMaxWidth().height(34.dp), idle = c.raised, border = if (open) c.accent else c.line, hint = "${treeNote(treeWord(field, field.label))}: $title") {
                Label(title, Modifier.align(Alignment.CenterStart).padding(start = 10.dp, end = 30.dp))
                Glyph("down", c.dim, c.dim, 18.dp, Modifier.align(Alignment.CenterEnd).padding(end = 0.dp).then(Modifier.at((-6).dp, 0.dp)))
            }
            MenuPopup(open, { open = false }) { for ((value, name) in options) PictureItem(treeWord(field, name), true, null, value == now) { open = false; onChange(value) } }
        }
    }
}

/** Number or expression, with a small keypad. The keyboard opens only when it is asked for. [onKeypad] is the last key of the keypad. */
@Composable
fun ValueField(text: String, onText: (String) -> Unit, name: String, modifier: Modifier, unit: String = "", wrong: Boolean = false, letters: Boolean = false, focused: Boolean = false, parameters: List<String> = emptyList(), onKeypad: (() -> Unit)? = null, onDone: () -> Unit) {
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(letters) { if (!letters) typing = false }
    if (!letters && !typing) NumberField(text, onText, name, modifier, unit, wrong, focused, parameters, { typing = true }, onDone, onKeypad ?: onDone)
    else TextValueField(text, onText, name, modifier, unit, wrong, focused || letters || typing, { typing = it }, onDone)
}
@Composable
private fun TextValueField(text: String, onText: (String) -> Unit, name: String, modifier: Modifier, unit: String, wrong: Boolean, focused: Boolean, onFocus: (Boolean) -> Unit, onDone: () -> Unit) {
    val c = LocalPalette.current
    val shown = Texts.typed(text)
    var field by remember { mutableStateOf(TextFieldValue(shown, TextRange(0, shown.length))) }
    if (field.text != shown) field = TextFieldValue(shown, if (field.text.length == shown.length) field.selection else TextRange(shown.length)) // changed from outside, or a point that became a comma
    val request = remember { FocusRequester() }
    var has by remember { mutableStateOf(false) }
    var entered by remember { mutableLongStateOf(0) }
    if (focused) LaunchedEffect(Unit) { request.requestFocus() }
    val plain = Form.number(text) != null
    var goesOn by remember { mutableStateOf(focused && !plain) } // the first letter came from a real keyboard
    BasicTextField(
        field, {
            // The tap that enters the field also places the cursor. The whole value stays selected, so typing replaces it.
            if (it.text != field.text || SystemClock.uptimeMillis() - entered > 400) { field = it; val typed = if (Texts.english || '(' in it.text) it.text else it.text.replace(',', '.'); if (typed != text) onText(typed) }
        },
        modifier.height(34.dp).background(c.raised, Rounded).border(1.dp, if (wrong) c.warning else if (has) c.accent else c.line, Rounded).focusRequester(request)
            .onFocusChanged { if (it.isFocused && !has) { entered = SystemClock.uptimeMillis(); field = field.copy(selection = TextRange(if (goesOn) field.text.length else 0, field.text.length)); goesOn = false }; if (has != it.isFocused) onFocus(it.isFocused); has = it.isFocused }
            .semantics { contentDescription = name },
        textStyle = TextStyle(color = if (wrong) c.warning else c.text, fontSize = 14.sp, textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { onDone() },
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Alignment.Center) {
                inner()
                if (plain && unit.isNotEmpty()) Label(unit, Modifier.align(Alignment.CenterEnd), 11, c.dim)
            }
        })
}

@Composable
fun ValueRow(field: Size, text: String, parameters: List<String>, result: Double?, wrong: Boolean, onDone: () -> Unit, onText: (String) -> Unit) {
    val c = LocalPalette.current
    var letters by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val label = treeLabel(field)
    val focus = LocalFocusManager.current
    val number = Form.number(text)
    val low = if (field.flips) -Double.MAX_VALUE else if (field.zero) 0.0 else field.step.coerceAtMost(number ?: field.step)
    fun change(d: Double) { if (number != null) onText(Format.number((number + d).coerceAtLeast(low))) }
    Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (field.flips) Pressable({ onText(Form.flipped(text)) }, Modifier.width(LABEL - 4.dp).height(34.dp), hint = tr("Flip {0}", inside(label))) {
            Label(label, Modifier.align(Alignment.CenterStart).padding(end = if (label.length < 9) 20.dp else 0.dp), fit = true)
            if (label.length < 9) Glyph("flip", c.dim, c.accent, 18.dp, Modifier.align(Alignment.CenterEnd))
        } else Label(label, Modifier.width(LABEL - 4.dp), fit = true)
        IconButton("minus", tr("Smaller {0}", inside(label)), { change(-field.step) }, enabled = number != null, size = 34.dp)
        ValueField(text, onText, tr("{0} value", label), Modifier.weight(1f), field.unit, wrong || result?.isNaN() == true, letters, parameters = parameters, onKeypad = { focus.clearFocus() }, onDone = onDone)
        IconButton("plus", tr("Larger {0}", inside(label)), { change(field.step) }, enabled = number != null, size = 34.dp)
        Box {
            IconButton("fx", tr("Expression for {0}", inside(label)), { if (parameters.isEmpty() || letters) letters = !letters else choosing = true }, lit = letters, size = 32.dp)
            MenuPopup(choosing, { choosing = false }) {
                for (p in parameters) PictureItem(p, true, "fx") { choosing = false; onText(if (number != null || text.isBlank()) p else "$text$p") }
                MenuLine()
                PictureItem(tr("Use the keyboard"), true, "text") { choosing = false; letters = true }
            }
        }
    }
    if (number == null && result != null && !result.isNaN()) Label("= ${Texts.typed(Format.number(result))} ${field.unit}", Modifier.padding(start = 12.dp + LABEL, top = 2.dp), 11, c.dim)
}

/** Where each command of the marking menu is, clockwise from the top. */
val MENU_PLACES = listOf(0f to -58f, 104f to -58f, 86f to 0f, 104f to 58f, 0f to 58f, -104f to 58f, -86f to 0f, -104f to -58f)

/** The same for the menu itself, whose icons stand in a ring. */
internal fun ringPlace(i: Int) = Offset(68 * sin(i * PI / 4).toFloat(), -68 * cos(i * PI / 4).toFloat())

/** Marking menu: the pen button, a right click, or its own button when there is no pen. An icon says its name while the pen or mouse rests above it, or while a finger is held on it. */
@Composable
fun MarkingMenu(work: Workspace, actions: Actions, width: Float, height: Float) {
    val scene = work.scene
    val at = scene.menuAt ?: return
    val c = LocalPalette.current
    val x = at.x.coerceIn(100f, maxOf(100f, width - 100))
    val y = at.y.coerceIn(100f, maxOf(100f, height - 100))
    fun close() { scene.menuAt = null }
    BackHandler { close() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }) {
        Spacer(Modifier.at((x - 14).dp, (y - 14).dp).size(28.dp).border(2.dp, c.accent, CircleShape))
        val menu = if (scene.sketch != null) actions.settings.sketchMenu else actions.settings.menu
        menu.take(MENU_PLACES.size).forEachIndexed { i, command ->
            if (command == Command.None) return@forEachIndexed
            val place = ringPlace(i)
            val enabled = command.enabled(work)
            Pressable({ close(); command.run(work, actions) }, Modifier.at((x + place.x - 24).dp, (y + place.y - 24).dp).size(48.dp), enabled, hint = command.title, idle = c.panel, border = c.line, shape = CircleShape, hintAt = if (place.y > 0) 52.dp else (-32).dp, hintOnHold = true) {
                Glyph(command.glyph, if (enabled) c.text else c.off, if (enabled) c.accent else c.off, 26.dp)
            }
        }
    }
}
