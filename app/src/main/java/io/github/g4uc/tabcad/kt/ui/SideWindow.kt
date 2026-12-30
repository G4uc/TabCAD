package io.github.g4uc.tabcad.kt.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.Settings
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.trace

/** How far the window at the right was moved from its usual place, in dp. All these windows share it, and it is kept. */
class WindowPlace(private val settings: Settings) {
    var shift by mutableStateOf(Offset(settings.windowX, settings.windowY)); private set
    var least = Offset.Zero // how far the edges of the view let it go
    var high = 0 // px, for the log
    var most = Offset.Zero
    private val real get() = Offset(shift.x.coerceIn(least.x, most.x), shift.y.coerceIn(least.y, most.y))
    val moved by derivedStateOf { shift != Offset.Zero } // so that nothing is composed again while the window follows the finger
    /** It has left the right corner, so what was put beside it can go there. */
    val away by derivedStateOf { shift.x < -132 }
    /** Only a small tab at the right edge is left of it. */
    var folded by mutableStateOf(false); private set
    var pulled by mutableStateOf(false); private set // a finger holds it
    private var from = Offset.Zero
    fun fold(on: Boolean) { if (folded != on) { folded = on; trace("window folded $on") } }
    fun move(by: Offset) { if (!pulled) { from = shift; pulled = true }; shift += by }
    /** Pushed far over the right edge it goes in there, and comes back later to where it was. */
    fun drop() { pulled = false; if (shift.x > most.x + 60) { shift = from; fold(true) } else settle() }
    fun settle(at: Offset = real) {
        shift = if (at.getDistance() < 12) Offset.Zero else at
        settings.windowX = shift.x
        settings.windowY = shift.y
        trace("window at ${shift.x.toInt()} ${shift.y.toInt()} high $high")
    }
}
val LocalWindowPlace = compositionLocalOf<WindowPlace?> { null }

/** The heading of such a window moves it; a double tap brings it back. */
fun Modifier.movesWindow(place: WindowPlace?): Modifier = if (place == null) this else this
    .pointerInput(place) {
        awaitEachGesture {
            val finger = awaitFirstDown(requireUnconsumed = false).id
            var far = Offset.Zero
            var moving = false
            try { while (true) {
                val now = awaitPointerEvent().changes.firstOrNull { it.id == finger } ?: break
                far += now.positionChange()
                if (!moving && (!now.pressed || far.getDistance() < 4.dp.toPx())) { if (now.pressed) continue else break }
                moving = true
                now.consume()
                place.move(Offset(far.x.toDp().value, far.y.toDp().value)) // the first time also the way until here, so that it stays under the finger
                far = Offset.Zero
                if (!now.pressed) break // only now, because Android guesses ahead while a finger moves and corrects it here
            } } finally { if (moving) place.drop() } // also when the window closes under the finger
        }
    }
    .pointerInput(place) { detectTapGestures(onDoubleTap = { place.settle(Offset.Zero) }) }

/** What is left of a window that was hidden into the edge: [arrow] points to where it comes out, [glyph] says which one it is. */
@Composable
fun SideTab(arrow: String, glyph: String, hint: String, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalPalette.current
    Panel(modifier) {
        Pressable(onClick, Modifier.size(40.dp, 58.dp), hint = hint) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Glyph(arrow, c.text, c.accent, 22.dp); Glyph(glyph, c.text, c.accent, 22.dp) }
        }
    }
}

/** Puts a window to the right, [top] below the upper edge, or where it was moved to. It never leaves the view, and its height does not depend on where it is. On a phone it begins at the bottom, so that the middle stays free.
 *  Folded it is only not placed, because it makes the preview and answers the key Back; [ends] are then the buttons that end the command. */
@Composable
fun SideWindow(place: WindowPlace, top: Dp, ends: @Composable () -> Unit = {}, window: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    val folded = place.folded
    LaunchedEffect(folded) { if (folded) focus.clearFocus() }
    Layout({
        CompositionLocalProvider(LocalWindowPlace provides place, content = window)
        if (folded) Panel(Modifier.layoutId("tab").systemGestureExclusion().pointerInput(place) {
            var far = 0f
            detectHorizontalDragGestures({ far = 0f }) { change, by -> change.consume(); far += by; if (far < -16.dp.toPx()) place.fold(false) }
        }) {
            IconButton("left", tr("Show the window"), { place.fold(false) }, size = 44.dp)
            ends()
        }
    }, Modifier.fillMaxSize()) { items, space ->
        val edge = 8.dp.roundToPx()
        val above = top.roundToPx()
        val all = items.map { it.layoutId to it.measure(Constraints(maxWidth = space.maxWidth, maxHeight = (space.maxHeight - above - edge).coerceAtLeast(0))) }
        layout(space.maxWidth, space.maxHeight) {
            for ((id, it) in all) {
                if (id == "tab") { if (all.size > 1) it.place(space.maxWidth - it.width, above.coerceAtMost((space.maxHeight - it.height).coerceAtLeast(0))); continue }
                if (folded) continue
                val home = space.maxWidth - it.width - edge
                val start = if (space.maxWidth < 600.dp.roundToPx()) (space.maxHeight - it.height - 60.dp.roundToPx()).coerceAtLeast(above) else above
                val right = (space.maxWidth - it.width).coerceAtLeast(0)
                val low = (space.maxHeight - 48.dp.roundToPx()).coerceAtLeast(0)
                val x = (home + place.shift.x.dp.roundToPx()).coerceIn(0, if (place.pulled) maxOf(right, space.maxWidth - 48.dp.roundToPx()) else right)
                val y = (start + place.shift.y.dp.roundToPx()).coerceIn(0, low)
                place.least = Offset((-home).toDp().value, (-start).toDp().value)
                place.most = Offset((right - home).toDp().value, (low - start).toDp().value)
                place.high = it.height; it.placeWithLayer(x, y) // drawn once and only shifted
            }
        }
    }
}
