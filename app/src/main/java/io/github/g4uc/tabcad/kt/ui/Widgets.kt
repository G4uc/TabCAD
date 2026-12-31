package io.github.g4uc.tabcad.kt.ui

import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.Tip
import io.github.g4uc.tabcad.kt.debug
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace
import kotlinx.coroutines.delay

val Rounded = RoundedCornerShape(4.dp)

/** With [fit] a text that is too long gets up to a quarter smaller before it is cut off: some languages need more room than English. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Int = 13, color: Color = LocalPalette.current.text, bold: Boolean = false, lines: Int = 1, align: TextAlign = TextAlign.Start, font: FontFamily? = null, fit: Boolean = false, onCut: ((Boolean) -> Unit)? = null) {
    var part by remember(text, size) { mutableFloatStateOf(1f) }
    if (debug) remember(text) { Texts.missed(text) }
    BasicText(text, modifier, TextStyle(color = color, fontSize = (size * part).sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, fontFamily = font, textAlign = align),
        onTextLayout = if (fit || debug || onCut != null) { l -> onCut?.invoke(l.hasVisualOverflow); if (l.hasVisualOverflow) { if (fit && part > 0.78f) part -= 0.06f else trace("cut off: $text") } } else null, overflow = TextOverflow.Ellipsis, maxLines = lines)
}

/** A text that may not have room for all of itself: then a tap shows it in a window. */
@Composable
fun LongLabel(text: String, modifier: Modifier = Modifier, size: Int = 13, color: Color = LocalPalette.current.text, bold: Boolean = false, lines: Int = 1, fit: Boolean = false) {
    var cut by remember(text) { mutableStateOf(false) }
    var open by remember(text) { mutableStateOf(false) }
    Label(text, if (cut) Modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { open = true }.then(modifier) else modifier, size, color, bold, lines, fit = fit, onCut = { cut = it })
    if (open) MessageBox(text, { open = false }) { DialogButton(tr("Close"), { open = false }, primary = true) }
}

/** Something to press, with the state colours all controls share. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Pressable(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, lit: Boolean = false, hint: String? = null,
    idle: Color = Color.Transparent, border: Color = Color.Transparent, shape: Shape = Rounded, hintAt: Dp = 34.dp, hintOnHold: Boolean = false, tip: Tip? = null, tipBeside: Boolean = false, content: @Composable BoxScope.() -> Unit,
) {
    val c = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    var held by remember { mutableStateOf(false) } // a finger rests on it: that shows the name and presses nothing
    if (hintOnHold) LaunchedEffect(pressed) { if (!pressed) held = false }
    Box(
        modifier.background(if (pressed && enabled) c.pressed else if ((hovered && enabled) || lit) c.hover else idle, shape).border(1.dp, border, shape)
            .hoverable(source).then(if (hintOnHold) Modifier.combinedClickable(source, null, role = Role.Button, onLongClick = { held = true }) { if (enabled) onClick() }.semantics { if (!enabled) disabled() } /* also a grey one says its name */ else if (tip != null) Modifier.clickable(source, null, role = Role.Button) { if (enabled) onClick() }.semantics { if (!enabled) disabled() } /* and what it does */ else Modifier.clickable(source, null, enabled, role = Role.Button, onClick = onClick))
            .then(if (hint != null) Modifier.semantics { contentDescription = hint } else Modifier),
        Alignment.Center,
    ) {
        content()
        if (tip != null) TipWindow(tip, hovered, pressed, tipBeside) else if (hint != null) Hint(hint, hovered && !pressed || held, hintAt, if (held) 0 else 600)
    }
}

/** Beside its control and never over it: a window under the mouse would take the mouse away from the control and blink. */
private class TipPlace(private val gap: Int, private val beside: Boolean, private val home: () -> IntOffset) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val at = anchorBounds.translate(home())
        val (w, h) = popupContentSize
        fun inside(at: Int, size: Int, all: Int) = at.coerceAtMost(all - size).coerceAtLeast(0)
        if (beside) {
            val right = at.right + gap
            val left = at.left - gap - w
            if (right + w <= windowSize.width || left >= 0) return IntOffset(if (right + w <= windowSize.width) right else left, inside(at.top, h, windowSize.height))
        }
        val below = at.bottom + gap
        return IntOffset(inside(at.center.x - w / 2, w, windowSize.width), if (below + h <= windowSize.height) below else (at.top - gap - h).coerceAtLeast(0))
    }
}

/** Where the window of a menu is in that of the app: a window opened from it counts from there. */
private fun windowPlace(view: View): IntOffset {
    val app = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window?.decorView ?: return IntOffset.Zero
    val here = IntArray(2).also(view.rootView::getLocationOnScreen)
    val there = IntArray(2).also(app::getLocationOnScreen)
    return IntOffset(here[0] - there[0], here[1] - there[1])
}

/** What a tool does, while the pen or mouse rests above it. After a press it stays away until the pen or mouse comes back. */
@Composable
private fun TipWindow(tip: Tip, hovered: Boolean, pressed: Boolean, beside: Boolean) {
    var visible by remember { mutableStateOf(false) }
    var quiet by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, pressed) {
        visible = false
        quiet = hovered && (quiet || pressed)
        if (hovered && !quiet) { delay(700); visible = true; trace("tip ${tip.title}") }
    }
    if (!visible) return
    val c = LocalPalette.current
    val density = LocalDensity.current
    val view = LocalView.current
    val place = remember(density, beside, view) { with(density) { TipPlace(6.dp.roundToPx(), beside) { windowPlace(view) } } }
    Popup(place, properties = PopupProperties(focusable = false)) {
        Scaled(density) {
            Column(Modifier.widthIn(max = 250.dp).background(c.raised, Rounded).border(1.dp, c.line, Rounded).padding(10.dp, 7.dp)) {
                Label(if (tip.keys.isEmpty()) tip.title else "${tip.title}  (${tip.keys})", size = 13, bold = true)
                Label(tip.text, Modifier.padding(top = 2.dp), 12, if (c.contrast) c.text else c.dim, lines = 5)
            }
        }
    }
}

/** Name of a control while the pen or mouse rests above it. */
@Composable
internal fun Hint(text: String, near: Boolean, at: Dp = 34.dp, wait: Long = 600) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(near) { visible = false; if (near) { delay(wait); visible = true } }
    if (!visible) return
    val c = LocalPalette.current
    val drop = with(LocalDensity.current) { at.roundToPx() }
    val density = LocalDensity.current
    Popup(Alignment.TopCenter, IntOffset(0, drop), properties = PopupProperties(focusable = false)) {
        Scaled(density) { Label(text, Modifier.background(c.raised, Rounded).border(1.dp, c.line, Rounded).padding(8.dp, 5.dp), 12) }
    }
}

@Composable
fun IconButton(glyph: String, hint: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, lit: Boolean = false, size: Dp = 40.dp, tip: Tip? = null) {
    val c = LocalPalette.current
    Pressable(onClick, modifier.size(size), enabled, lit, hint, tip = tip) {
        Glyph(glyph, if (enabled) c.text else c.off, if (enabled) c.accent else c.off, 22.dp)
    }
}

/** Ribbon tool: large icon with its name underneath. */
@Composable
fun RibbonTool(glyph: String, name: String, onClick: () -> Unit, enabled: Boolean = true, lit: Boolean = false, width: Dp = 62.dp, tip: Tip? = null) {
    val c = LocalPalette.current
    Pressable(onClick, Modifier.widthIn(min = width).height(60.dp), enabled, lit, border = if (lit) c.accent else Color.Transparent, tip = tip) {
        Column(Modifier.padding(horizontal = if (width < 50.dp) 2.dp else if (width < 62.dp) 4.dp else 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(glyph, if (enabled) c.text else c.off, if (enabled) c.accent else c.off, 30.dp)
            Spacer(Modifier.height(5.dp))
            Label(name, size = 12, color = if (enabled) c.text else c.off)
        }
    }
}

@Composable
fun DialogButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
    val c = LocalPalette.current
    val filled = primary && enabled
    Box(modifier.widthIn(min = 80.dp).height(36.dp).background(if (filled) c.accent else Color.Transparent, Rounded)) {
        Pressable(onClick, Modifier.matchParentSize(), enabled, idle = if (filled) c.accent else if (enabled) c.raised else c.panel, border = if (filled) c.accent else c.line) {}
        Label(text, Modifier.align(Alignment.Center).padding(horizontal = 12.dp), color = if (!enabled) c.off else if (primary) c.onAccent else c.text, align = TextAlign.Center, fit = true)
    }
}

/** Moves a window up, over the ribbon if need be, as long as the keyboard of Android would cover its lower part. */
@Composable
fun Modifier.aboveKeyboard(): Modifier {
    val keyboard = WindowInsets.ime
    return layout { content, space ->
        val it = content.measure(space)
        val scale: Density = this
        val edge = 4.dp.roundToPx()
        layout(it.width, it.height) {
            val high = keyboard.getBottom(scale)
            val at = coordinates
            val up = if (high == 0 || at == null) 0 else {
                val top = at.positionInRoot().y.toInt()
                (top + it.height + edge - (at.findRootCoordinates().size.height - high)).coerceIn(0, top.coerceAtLeast(0))
            }
            it.place(0, -up)
        }
    }
}

/** Whether the bars of Android are hidden */
val LocalFullScreen = compositionLocalOf { false }
fun WindowInsetsControllerCompat.useWholeScreen(on: Boolean) {
    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
}

/** Popups and dialogs are windows of their own, which know only the size that Android gives them. Each would also bring back the bars of Android. */
@Composable
fun Scaled(outside: Density, content: @Composable () -> Unit) {
    val view = LocalView.current
    if (LocalFullScreen.current) LaunchedEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) WindowCompat.getInsetsController(window, view).useWholeScreen(true)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) view.windowInsetsController?.run { systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(android.view.WindowInsets.Type.systemBars()) }
    }
    CompositionLocalProvider(LocalDensity provides Density(outside.density, LocalDensity.current.fontScale), content = content)
}

@Composable
fun ScaledDialog(onClose: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Dialog(onClose, properties) { Scaled(density, content) }
}

/** Floating panel over the 3D view; touches on it never reach the model. */
/** In the pane of the layout with the tree a window has no frame of its own. */
val LocalDocked = compositionLocalOf { false }

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPalette.current
    val frame = if (LocalDocked.current) Modifier.background(c.panel) else Modifier.shadow(2.dp, Rounded).background(c.panel, Rounded).border(1.dp, c.line, Rounded)
    Column(modifier.then(frame).pointerInput(Unit) {}, content = content)
}

/** What is in a window between its heading and its buttons: it scrolls when there is not enough room, so the buttons are always seen. */
@Composable
fun ColumnScope.Scrolled(most: Dp = Dp.Infinity, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.weight(1f, false).heightIn(max = most).verticalScroll(rememberScrollState()), content = content)

private val MenuShape = RoundedCornerShape(14.dp)
private val RowShape = RoundedCornerShape(topEnd = 9.dp, bottomEnd = 9.dp) // the stripe of a chosen row stands at the straight side
private val MENU_ROOM = 12.dp // around a menu, for its shadow

/** Below its button, or above it when there is no room below. */
private class MenuPlace(private val drop: Int, private val room: Int, private val onSide: (Boolean) -> Unit) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val below = anchorBounds.top + drop - room
        val above = anchorBounds.top - popupContentSize.height + room / 2
        val up = below + popupContentSize.height - room > windowSize.height && above + room >= 0
        onSide(up)
        val x = anchorBounds.left - room
        return IntOffset(x.coerceAtMost(windowSize.width - popupContentSize.width + room).coerceAtLeast(-room),
            if (up) above else below.coerceAtMost(windowSize.height - popupContentSize.height + room).coerceAtLeast(-room))
    }
}

/** [drop] is the way from the top of the button to the menu. */
@Composable
fun MenuPopup(open: Boolean, onClose: () -> Unit, drop: Dp = 40.dp, content: @Composable ColumnScope.() -> Unit) {
    if (!open) return
    val c = LocalPalette.current
    val density = LocalDensity.current
    var up by remember { mutableStateOf(false) }
    val place = remember(density, drop) { with(density) { MenuPlace(drop.roundToPx(), MENU_ROOM.roundToPx()) { up = it } } }
    Popup(place, onClose, PopupProperties(focusable = true)) {
        Scaled(density) {
            val shown = remember { Animatable(0f) }
            LaunchedEffect(Unit) { shown.animateTo(1f, tween(130)) }
            Column(
                Modifier.padding(MENU_ROOM).graphicsLayer {
                    alpha = shown.value
                    scaleX = 0.95f + 0.05f * shown.value
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(0f, if (up) 1f else 0f)
                }.shadow(8.dp, MenuShape).background(c.panel, MenuShape).border(1.dp, c.line, MenuShape).width(250.dp).verticalScroll(rememberScrollState()).padding(top = 5.dp, end = 5.dp, bottom = 5.dp),
                content = content)
        }
    }
}

/** A row of a menu; the chosen one has a stripe at its left. */
@Composable
fun MenuRow(onClick: () -> Unit, enabled: Boolean = true, picked: Boolean = false, tall: Boolean = false, hint: String? = null, tip: Tip? = null, content: @Composable BoxScope.() -> Unit) {
    val c = LocalPalette.current
    val low = LocalConfiguration.current.screenHeightDp < 480 // a phone on its side
    val tint = if (!picked) Color.Transparent else if (c.contrast) c.hover else c.accent.copy(alpha = 0.13f)
    Pressable(onClick, Modifier.fillMaxWidth().height((if (low) 38 else 44).dp + if (tall) 8.dp else 0.dp).semantics { selected = picked }, enabled, hint = hint, idle = tint, shape = RowShape, tip = tip, tipBeside = true) {
        if (picked) Spacer(Modifier.align(Alignment.CenterStart).width(3.dp).fillMaxHeight().background(c.accent))
        content()
    }
}

@Composable
fun MenuItem(text: String, enabled: Boolean = true, onClick: () -> Unit) = PictureItem(text, enabled, null, onClick = onClick)

/** The same with a picture in front. [note] says more about the chosen one and takes no room in the others; [danger] is for what takes something away. */
@Composable
fun PictureItem(text: String, enabled: Boolean, glyph: String?, picked: Boolean = false, note: String? = null, danger: Boolean = false, tip: Tip? = null, onClick: () -> Unit) {
    val c = LocalPalette.current
    val more = note?.takeIf { picked }
    val ink = if (!enabled) c.off else if (danger) c.warning else c.text
    MenuRow(onClick, enabled, picked, more != null, tip = tip) {
        if (glyph != null) Glyph(glyph, ink, if (!enabled) c.off else if (danger) c.warning else c.accent, 21.dp, Modifier.align(Alignment.CenterStart).padding(start = 13.dp))
        Column(Modifier.align(Alignment.CenterStart).padding(start = if (glyph != null) 44.dp else 14.dp, end = 10.dp)) {
            Label(text, size = 14, color = ink, bold = picked, fit = true)
            if (more != null) Label(more, Modifier.clearAndSetSemantics {}, 12, if (c.contrast) c.text else c.dim) // the name of the row stays its own
        }
    }
}

@Composable
fun MenuLine() = Spacer(Modifier.fillMaxWidth().padding(start = 14.dp, end = 9.dp, top = 4.dp, bottom = 4.dp).height(1.dp).background(LocalPalette.current.line))

@Composable
fun MessageBox(text: String, onClose: () -> Unit, buttons: @Composable () -> Unit) {
    val c = LocalPalette.current
    ScaledDialog(onClose) {
        Column(Modifier.widthIn(max = 420.dp).background(c.panel, RoundedCornerShape(6.dp)).border(1.dp, c.line, RoundedCornerShape(6.dp)).padding(18.dp)) {
            Label(text, size = 15, lines = 8)
            Spacer(Modifier.height(16.dp))
            buttons()
        }
    }
}

fun Modifier.at(x: Dp, y: Dp) = offset(x, y)
