package io.github.g4uc.tabcad.kt.ui

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeometrySize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.g4uc.tabcad.kt.Form
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * A field for a number or an expression. It has its own small keypad beside it, so the keyboard of Android stays
 * closed and nothing is covered. [onLetters] asks for the real keyboard, for functions and the like.
 * One tap puts the cursor between two digits, two taps select a number up to the next sign, three select everything.
 */
@Composable
internal fun NumberField(text: String, onText: (String) -> Unit, name: String, modifier: Modifier, unit: String, wrong: Boolean, focused: Boolean, parameters: List<String>, onLetters: () -> Unit, onEnter: () -> Unit, onDone: () -> Unit) {
    val c = LocalPalette.current
    val focus = LocalFocusManager.current
    val request = remember { FocusRequester() }
    var has by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(true) } // the next digit replaces the whole number
    var from by remember { mutableIntStateOf(0) } // what is selected when it is not all; the cursor where both are the same
    var to by remember { mutableIntStateOf(0) }
    val taps = remember { Taps() }
    val latest = remember { arrayOf(text) } // two quick digits can come before the next drawing brings the new text
    if (text != latest[0]) { // changed from outside: a cursor at the end stays at the end
        if (!all && to >= latest[0].length) { from = text.length; to = text.length }
        latest[0] = text
        taps.given = true
    }
    fun start() = if (all) 0 else from.coerceIn(0, latest[0].length)
    fun end() = if (all) latest[0].length else to.coerceIn(0, latest[0].length)
    fun select(a: Int, b: Int = a) { all = false; from = a; to = b }
    fun say(new: String, cursor: Int = new.length) { latest[0] = new; taps.given = false; select(cursor.coerceIn(0, new.length)); onText(new) }
    fun replace(new: String) { val a = start(); say(latest[0].take(a) + new + latest[0].drop(end()), a + new.length) }
    fun tapped(at: Int) {
        val now = latest[0]
        val times = taps.count(at)
        if (!has) { taps.enter = if (now.isEmpty() || Form.number(now) != null) -1 else at; request.requestFocus() }
        else if (times == 1 && taps.given && Form.number(now) != null) all = true // a number that nobody typed is replaced as a whole
        else if (times == 1) select(at)
        else if (times == 2) { val part = numberAt(now, at); select(part.first, part.last + 1) }
        else all = true
        taps.given = false
        trace("number $now selected ${start()} ${end()}")
    }
    if (focused) LaunchedEffect(Unit) { request.requestFocus() }
    fun put(sign: Char) {
        val now = latest[0]
        if (sign in "+-*/)") { if (now.isNotEmpty() || sign == '-') { val b = end(); say(now.take(b) + sign + now.drop(b), b + 1) }; return } // goes on with what is there
        val before = now.take(start()).takeLastWhile { it.isDigit() || it == '.' }
        if (sign == '.' && '.' in before + now.drop(end()).takeWhile { it.isDigit() || it == '.' }) return
        replace(if (sign == '.' && before.isEmpty()) "0." else sign.toString())
    }
    fun back() {
        if (start() != end()) return replace("")
        val before = latest[0].take(end())
        val whole = parameters.filter { before.endsWith(it) && before.dropLast(it.length).lastOrNull()?.let { b -> b.isLetterOrDigit() || b == '_' } != true }.maxByOrNull { it.length }
        val less = before.dropLast(whole?.length ?: 1)
        say(less + latest[0].drop(before.length), less.length)
    }
    fun flip() {
        val now = latest[0]
        val keep = all
        val new = if (Form.number(now) != null || now.isEmpty()) { if (now.startsWith("-")) now.drop(1) else "-$now" } else if (now.startsWith("-(") && now.endsWith(")")) now.drop(2).dropLast(1) else "-($now)"
        val front = if (new.startsWith("-(")) 2 else if (now.startsWith("-(")) -2 else new.length - now.length // signs added in front of the cursor
        say(new, end() + front)
        all = keep && now.isNotEmpty()
    }
    val line = remember { TextLine() }
    val tap by rememberUpdatedState(::tapped)
    Box(
        modifier.height(34.dp).background(c.raised, Rounded).border(1.dp, if (wrong) c.warning else if (has) c.accent else c.line, Rounded)
            .focusRequester(request).onFocusChanged { if (it.isFocused && !has) { if (taps.enter < 0) all = true else select(taps.enter); taps.enter = -1 }; has = it.isFocused }
            .onKeyEvent { e -> // a real keyboard works too
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val sign = e.utf16CodePoint.takeIf { it >= 32 && it != 127 }?.toChar()
                when {
                    e.key == Key.Enter || e.key == Key.NumPadEnter -> onEnter()
                    e.key == Key.Backspace -> back()
                    e.key == Key.Delete -> if (start() != end()) replace("") else { val a = end(); say(latest[0].take(a) + latest[0].drop(a + 1), a) }
                    e.key == Key.DirectionLeft -> select(if (start() != end()) start() else (end() - 1).coerceAtLeast(0))
                    e.key == Key.DirectionRight -> select(if (start() != end()) end() else (end() + 1).coerceAtMost(latest[0].length))
                    e.key == Key.MoveHome -> select(0)
                    e.key == Key.MoveEnd -> select(latest[0].length)
                    e.key == Key.A && e.isCtrlPressed -> all = true
                    sign == null || e.isCtrlPressed || e.isAltPressed -> return@onKeyEvent false
                    sign == '-' && all -> say("-")
                    sign.isDigit() || sign in ".+-*/)" -> put(sign)
                    sign == ',' && latest[0].none { it == '(' } -> put('.')
                    else -> replace(sign.toString())
                }
                true
            }
            .focusable().tapsText(line) { tap(it) }
            .semantics { contentDescription = name },
        Alignment.Center,
    ) {
        TypedText(shown(text), line, start(), end(), has, 14, if (wrong) c.warning else c.text, Modifier.padding(horizontal = 6.dp))
        if (unit.isNotEmpty() && (text.isEmpty() || Form.number(text) != null)) Label(unit, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp), 11, c.dim)
        if (has) {
            BackHandler { focus.clearFocus() }
            Keypad(shown(text), start(), end(), { tap(it) }, parameters, ::put, ::replace, ::back, ::flip, onLetters, onDone)
        }
    }
}
private fun shown(text: String) = Texts.typed(text).replace('*', '×').replace('/', '÷') // as many signs as in the text, so that a place in one is a place in the other

/** The number or the name around the place [at], up to the next sign; nothing between two signs. */
internal fun numberAt(text: String, at: Int): IntRange {
    fun part(c: Char) = c.isLetterOrDigit() || c == '.' || c == '_'
    var a = at.coerceIn(0, text.length)
    var b = a
    while (a > 0 && part(text[a - 1])) a--
    while (b < text.length && part(text[b])) b++
    return a until b
}

/** Taps that follow each other quickly at one place */
private class Taps {
    var enter = -1 // where the tap that enters the field puts the cursor
    var given = false // the text was put in by a button or an arrow
    private var last = 0L
    private var place = 0
    private var times = 0
    fun count(at: Int): Int {
        val now = SystemClock.uptimeMillis()
        times = if (now - last < 400 && abs(at - place) <= 1) times + 1 else 1
        last = now; place = at
        return times
    }
}

/** Where the letters of a [TypedText] are */
private class TextLine {
    var layout by mutableStateOf<TextLayoutResult?>(null)
    var text: LayoutCoordinates? = null
    var around: LayoutCoordinates? = null
    fun x(i: Int) = layout?.let { it.getHorizontalPosition(i.coerceIn(0, it.layoutInput.text.length), true) } ?: 0f
    /** The place between two letters that is nearest to a tap on what is [around] the text */
    fun at(tap: Offset): Int? {
        val inside = text?.takeIf { it.isAttached } ?: return null
        val outside = around?.takeIf { it.isAttached } ?: return null
        return layout?.getOffsetForPosition(Offset(inside.localPositionOf(outside, tap).x, 1f))
    }
}
private fun Modifier.tapsText(line: TextLine, onTap: (Int) -> Unit) =
    onGloballyPositioned { line.around = it }.pointerInput(line) { detectTapGestures { tap -> line.at(tap)?.let(onTap) } }

/** A line of text with what is selected or with the cursor. Of a long one the part with the cursor is seen. */
@Composable
private fun TypedText(text: String, line: TextLine, from: Int, to: Int, marked: Boolean, size: Int, color: Color, modifier: Modifier) {
    val c = LocalPalette.current
    val scroll = rememberScrollState()
    LaunchedEffect(text, to, marked) {
        withFrameNanos {} // measured by then
        val x = line.x(if (marked) to else text.length).roundToInt()
        if (x < scroll.value) scroll.scrollTo(x) else if (x > scroll.value + scroll.viewportSize - 6) scroll.scrollTo(scroll.maxValue.coerceAtMost(x - scroll.viewportSize + 6))
    }
    Box(modifier.horizontalScroll(scroll, enabled = false)) {
        BasicText(text, Modifier.padding(horizontal = 2.dp).onGloballyPositioned { line.text = it }.drawBehind {
            if (!marked) return@drawBehind
            val a = line.x(from)
            if (from != to) drawRect(c.accent.copy(alpha = 0.35f), Offset(a, 0f), GeometrySize(line.x(to) - a, this.size.height))
            else drawRect(c.accent, Offset(a - 0.75f * density, 0f), GeometrySize(1.5f * density, this.size.height))
        }, TextStyle(color = color, fontSize = size.sp), onTextLayout = { line.layout = it }, softWrap = false, maxLines = 1)
    }
}

/** Where the keypad was moved to; it stays there for all fields until the app is closed. */
private var moved by mutableStateOf<IntOffset?>(null)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Keypad(text: String, from: Int, to: Int, onTap: (Int) -> Unit, parameters: List<String>, put: (Char) -> Unit, insert: (String) -> Unit, back: () -> Unit, flip: () -> Unit, letters: () -> Unit, done: () -> Unit) {
    val c = LocalPalette.current
    val gap = with(LocalDensity.current) { 14.dp.roundToPx() }
    var here by remember { mutableStateOf(false) } // moved while this field is being filled in
    var now by remember { mutableStateOf(IntOffset.Zero) }
    val place = remember(gap) {
        object : PopupPositionProvider { // at the side, so that the window with the field stays free
            private var opened: Pair<List<Int>, IntOffset>? = null // the keys stay under the fingers when the field moves up or down
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val last = IntOffset((windowSize.width - popupContentSize.width).coerceAtLeast(0), (windowSize.height - popupContentSize.height).coerceAtLeast(0))
                moved?.let {
                    val there = IntOffset(it.x.coerceIn(0, last.x), it.y.coerceIn(0, last.y))
                    if (here || !IntRect(there, popupContentSize).overlaps(anchorBounds)) { now = there; return there } // it never opens over its own field
                }
                return beside(anchorBounds, windowSize, popupContentSize, last).also { now = it }
            }
            private fun beside(anchorBounds: IntRect, windowSize: IntSize, popupContentSize: IntSize, last: IntOffset): IntOffset {
                val room = listOf(anchorBounds.left, windowSize.width, windowSize.height, popupContentSize.width, popupContentSize.height)
                opened?.let { (before, there) -> if (before == room) return there }
                val far = gap * 9 // the label and the button in front of the field
                val left = anchorBounds.left - far - popupContentSize.width
                val right = anchorBounds.right + far
                val there = if (left >= gap || right <= last.x) IntOffset(if (left >= gap) left else right, (anchorBounds.top - popupContentSize.height / 3).coerceIn(0, last.y))
                else { // no room at the sides of a narrow screen, so above the field or below it
                    val above = anchorBounds.top - gap - popupContentSize.height
                    IntOffset(last.x, if (above >= 0) above else (anchorBounds.bottom + gap).coerceAtMost(last.y))
                }
                opened = room to there
                return there
            }
        }
    }
    @Composable
    fun Key(k: Char, height: Int = 46) {
        val about = when (k) { '<' -> tr("Erase"); '~' -> tr("Change sign"); 'x' -> tr("Keyboard"); '!' -> tr("Done"); '+' -> tr("Plus"); '-' -> tr("Minus"); '*' -> tr("Times"); '/' -> tr("Divided by"); else -> tr("Key {0}", k) }
        val sign = k in "+-*/()"
        Pressable({ when (k) { '<' -> back(); '~' -> flip(); 'x' -> letters(); '!' -> done(); else -> put(k) } }, Modifier.size(50.dp, height.dp), idle = if (k == '!') c.accent else if (sign) c.panel else c.raised, border = c.line) {
            val ink = if (k == '!') c.onAccent else if (sign) c.accent else c.text
            Box(Modifier.semantics { contentDescription = about }) {
                when (k) {
                    '<' -> Glyph("erase", ink, c.accent, 24.dp)
                    '!' -> Glyph("check", ink, ink, 24.dp)
                    'x' -> Label("abc", size = 14, color = ink)
                    '~' -> Label("+/−", size = 15, color = ink)
                    '-' -> Label("−", size = 18, color = ink)
                    else -> Label(shown(k.toString()), size = 18, color = ink)
                }
            }
        }
    }
    val density = LocalDensity.current
    Popup(place, properties = PopupProperties(focusable = false)) {
        Scaled(density) {
            Column(Modifier.onGloballyPositioned { val p = it.positionOnScreen(); trace("keypad at ${p.x.toInt()} ${p.y.toInt()}") }.shadow(6.dp, Rounded).background(c.panel, Rounded).border(1.dp, c.line, Rounded).pointerInput(Unit) {}.padding(start = 6.dp, end = 6.dp, bottom = 6.dp), Arrangement.spacedBy(5.dp)) {
                // The grip, and the whole expression, which can be too long for the field. The line is always there, so that the keys stay where they are.
                Row(Modifier.width(325.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                    val drag = remember { KeypadDrag() }
                    Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = tr("Move the keypad") }
                        .pointerInteropFilter { e -> // the place on the screen, because the keypad moves away under the finger
                            when (e.actionMasked) {
                                MotionEvent.ACTION_DOWN -> drag.down(e, now)
                                MotionEvent.ACTION_MOVE -> if (drag.moves(e, 6 * density.density)) { here = true; moved = drag.place(e) }
                                MotionEvent.ACTION_UP -> if (drag.moving) { moved = now; trace("keypad moved to ${now.x} ${now.y}") } else if (drag.twice(e)) { here = false; moved = null; trace("keypad beside the field") }
                                MotionEvent.ACTION_CANCEL -> if (drag.moving) moved = now
                            }
                            true
                        }.padding(top = 6.dp), Alignment.CenterStart) { Glyph("grip", c.dim, c.dim, 20.dp) }
                    val line = remember { TextLine() }
                    val tap by rememberUpdatedState(onTap)
                    Box(Modifier.widthIn(max = 280.dp).fillMaxHeight().tapsText(line) { tap(it) }.padding(start = 6.dp, top = 6.dp, end = 6.dp), Alignment.CenterEnd) { TypedText(text, line, from, to, true, 15, c.text, Modifier) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (column in COLUMNS) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { for (k in column) Key(k, if (k == '!') 97 else 46) }
                }
                if (parameters.isNotEmpty()) Row(Modifier.width(325.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(5.dp)) {
                    for (p in parameters) Pressable({ insert(p) }, Modifier.height(38.dp), idle = c.hover, border = c.line, hint = tr("Parameter {0}", p)) { Label(p, Modifier.padding(horizontal = 12.dp), 14) }
                }
            }
        }
    }
}
private val COLUMNS = listOf("7410", "852.", "963x", "+-*/", "()", "<~!")

/** A finger on the grip of the keypad, in pixels of the screen */
private class KeypadDrag {
    private var x = 0f
    private var y = 0f
    private var from = IntOffset.Zero
    private var tapped = 0L
    var moving = false; private set
    fun down(e: MotionEvent, at: IntOffset) { x = e.rawX; y = e.rawY; from = at; moving = false }
    fun moves(e: MotionEvent, slop: Float): Boolean { if (hypot(e.rawX - x, e.rawY - y) > slop) moving = true; return moving }
    fun place(e: MotionEvent) = from + IntOffset((e.rawX - x).roundToInt(), (e.rawY - y).roundToInt())
    fun twice(e: MotionEvent): Boolean { val again = e.eventTime - tapped < 400; tapped = if (again) 0 else e.eventTime; return again }
}
