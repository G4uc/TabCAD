package io.github.g4uc.tabcad.kt.ui

import android.os.SystemClock
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.BrowserItem
import io.github.g4uc.tabcad.kt.Paint
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.treeStyle
import kotlin.math.floor

/** The bodies, sketches, folders and components of the part as a tree. */
@Composable
fun Browser(work: Workspace, modifier: Modifier, most: Dp = 306.dp, docked: Boolean = false) {
    val tabs = treeStyle && !docked
    val c = LocalPalette.current
    val scene = work.scene
    val part = work.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    var bodies by rememberSaveable { mutableStateOf(false) } // in the layout with the tree: these instead of the steps
    var adding by remember { mutableStateOf(false) }
    var closed by remember(part) { mutableStateOf(emptySet<String>()) }
    var renaming by remember(part) { mutableStateOf<BrowserItem?>(null) }
    val free = part?.canEdit == true && work.sketch == null
    val density = LocalDensity.current
    Panel(modifier.width(236.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Pressable({ expanded = !expanded }, Modifier.weight(1f).height(36.dp), hint = null) {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(if (expanded) "down" else "right", c.dim, c.dim, 18.dp)
                    if (!tabs) Label(if (docked) tr("SOLID BODIES") else tr("BROWSER"), Modifier.padding(start = 4.dp), 11, c.dim, bold = true)
                }
            }
            if (tabs) for ((name, on) in listOf(tr("FEATURES") to false, tr("BODIES") to true)) Pressable({ bodies = on; expanded = true }, Modifier.height(36.dp), hint = tr("{0} list", name)) {
                Label(name, Modifier.padding(horizontal = 9.dp), 11, if (bodies == on) c.accent else c.dim, bold = true)
                if (bodies == on) Spacer(Modifier.align(Alignment.BottomCenter).size(40.dp, 2.dp).background(c.accent))
            }
            Box {
                IconButton("newfolder", tr("New folder or component"), { adding = true }, enabled = free, size = 36.dp)
                MenuPopup(adding, { adding = false }) {
                    PictureItem(tr("New Component"), true, "newcomponent") { adding = false; expanded = true; work.arrange("new component", tr("Component added")) }
                    PictureItem(tr("New Folder"), true, "newfolder") { adding = false; expanded = true; work.arrange("new folder", tr("Folder added")) }
                }
            }
        }
        if (!expanded) return@Panel
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        if (tabs && !bodies) { FeatureTree(work, most); return@Panel }
        Entry(0, "file", part?.name ?: "")
        Entry(1, "grid", tr("Grid"), scene.gridVisible, scene::toggleGrid)
        Entry(1, "origin", tr("Origin"), scene.originVisible, scene::toggleOrigin)
        if (part?.isMesh == true) Entry(1, "block", tr("Mesh1"), scene.bodyVisible, scene::toggleBody)
        val items = part?.browser.orEmpty()
        val shown = ArrayList<BrowserItem>()
        val full = HashSet<String>()
        var hiddenBelow = Int.MAX_VALUE
        items.forEachIndexed { i, item ->
            if (item.depth > hiddenBelow) return@forEachIndexed
            hiddenBelow = Int.MAX_VALUE
            if (items.getOrNull(i + 1)?.let { it.depth > item.depth } == true) full += item.id
            if (item.id in full && item.id in closed) hiddenBelow = item.depth
            shown += item
        }
        val scroll = rememberScrollState()
        var held by remember(part) { mutableStateOf<Held?>(null) }
        val now by rememberUpdatedState(if (free) shown else emptyList())
        val target = held?.let { goal(it, shown, scroll.value, density) }
        val move by rememberUpdatedState({ to: Held? -> held = to })
        val drop by rememberUpdatedState({ h: Held ->
            val to = goal(h, now, scroll.value, density)
            held = null
            if (items.none { it.kind == "folder" || it.kind == "component" }) part?.say(tr("Make a folder first, with the button above"))
            else if (to != null) work.arrange("in ${h.item.id} ${to.ifEmpty { "-" }}", items.firstOrNull { it.id == to }?.name.let { if (it == null) tr("{0} moved to the top", h.item.name) else tr("{0} moved to {1}", h.item.name, it) })
        })
        Box(Modifier.draggedBodies(scroll, { now }, { move(it) }, { drop(it) })) {
            Column(Modifier.heightIn(max = 306.dp).verticalScroll(scroll).border(1.dp, if (target == "") c.accent else Color.Transparent, Rounded)) {
                for (item in shown) {
                    val shut = item.id in full && item.id in closed
                    ItemEntry(work, item, items, item.id in full, shut, free, target == item.id, { closed = if (shut) closed - item.id else closed + item.id }) { renaming = item }
                }
            }
            held?.let { h ->
                Lifted(h.at, "block", h.item.name)
                LaunchedEffect(h.item) { // near an edge the list goes on
                    val step = 5 * density.density
                    while (true) withFrameNanos {
                        val y = (held?.at?.y ?: 100f * density.density) / density.density
                        scroll.dispatchRawDelta(if (y < 20) -step else if (y > 286) step else 0f)
                    }
                }
            }
        }
    }
    renaming?.let { item -> Rename(item.name, { renaming = null }) { renaming = null; work.arrange("name ${item.id} $it", tr("Renamed")) } }
}

private val ROW = 34.dp
/** What is dragged, beside the finger */
@Composable
internal fun Lifted(at: Offset, glyph: String, name: String) {
    val c = LocalPalette.current
    Row(Modifier.offset { IntOffset((at.x - 20.dp.toPx()).toInt().coerceAtLeast(0), (at.y - ROW.toPx() / 2).toInt()) }.shadow(4.dp, Rounded).background(c.raised, Rounded).border(1.dp, c.accent, Rounded).height(ROW).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(glyph, c.dim, c.accent, 17.dp)
        Label(name, Modifier.widthIn(max = 140.dp).padding(start = 6.dp))
    }
}
/** A body on its way to another folder; [at] is where the finger is in the list. */
private class Held(val item: BrowserItem, val at: Offset)

/** The folder or component under the body that is held, "" for the top, null when it is there already. */
private fun goal(held: Held, shown: List<BrowserItem>, scrolled: Int, density: Density): String? {
    fun home(i: Int): String { // what is around an entry
        var depth = shown[i].depth
        for (k in i - 1 downTo 0) if (shown[k].depth < depth) { depth = shown[k].depth; if (shown[k].kind == "folder" || shown[k].kind == "component") return shown[k].id }
        return ""
    }
    val at = floor((held.at.y + scrolled) / with(density) { ROW.toPx() }).toInt()
    val over = shown.getOrNull(at)
    val to = if (over == null) "" else if (over.kind == "folder" || over.kind == "component") over.id else home(at)
    val from = shown.indexOfFirst { it.id == held.item.id }
    return to.takeIf { from >= 0 && it != home(from) }
}

/** Bodies follow the pen at once. */
private fun Modifier.draggedBodies(scroll: ScrollState, shown: () -> List<BrowserItem>, onMove: (Held?) -> Unit, onDrop: (Held) -> Unit): Modifier = dragged(scroll,
    { at -> shown().getOrNull(((at.y + scroll.value) / ROW.toPx()).toInt())?.takeIf { it.kind == "body" && at.x >= (58 + it.depth * 16).dp.toPx() } }, // left of it are the arrow and the eye
    { scroll.maxValue > 0 }, { item, at -> onMove(item?.let { Held(it, at) }) }, { item, at -> onDrop(Held(item, at)) })

/** Something of a list follows the pen at once. A finger lifts it by resting on it, or also at once when there is nothing to scroll. */
internal fun <T : Any> Modifier.dragged(key: Any, find: Density.(Offset) -> T?, scrolls: () -> Boolean, onMove: (T?, Offset) -> Unit, onDrop: (T, Offset) -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val item = find(down.position) ?: return@awaitEachGesture
        val free = down.type != PointerType.Touch || !scrolls()
        suspend fun AwaitPointerEventScope.next() = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed }
        val lifted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var pulled: Boolean? = null
            while (pulled == null) {
                val c = next()
                if (c == null) pulled = false else if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) pulled = free
            }
            pulled
        } ?: true
        if (!lifted) return@awaitEachGesture
        var at = down.position
        var moved = false
        onMove(item, at)
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            e.changes.forEach { it.consume() } // neither a tap nor scrolling
            if (!c.pressed) break
            moved = moved || (c.position - down.position).getDistance() > viewConfiguration.touchSlop
            at = c.position
            onMove(item, at)
        }
        if (moved) onDrop(item, at) else onMove(null, at)
    }
}

@Composable
private fun ItemEntry(work: Workspace, item: BrowserItem, all: List<BrowserItem>, full: Boolean, shut: Boolean, free: Boolean, aimed: Boolean, onFold: () -> Unit, onRename: () -> Unit) {
    val c = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var tapped by remember { mutableLongStateOf(0) }
    Box(Modifier.background(if (aimed) c.hover else Color.Transparent, Rounded).border(1.dp, if (aimed) c.accent else Color.Transparent, Rounded)) {
        Row(Modifier.fillMaxWidth().height(ROW), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width((2 + item.depth * 16).dp))
            if (full) Pressable(onFold, Modifier.width(24.dp).height(34.dp), hint = tr("Fold {0}", item.name)) { Glyph(if (shut) "right" else "down", c.dim, c.dim, 18.dp) } else Spacer(Modifier.width(24.dp))
            IconButton(if (work.seen(item)) "eye" else "eyeoff", tr("Show or hide {0}", item.name), { work.showItem(item) }, enabled = free || work.canShow(item), size = 32.dp)
            Pressable({ // the first tap selects at once, a second one soon after it opens the menu
                val now = SystemClock.uptimeMillis()
                if (now - tapped < 400) { tapped = 0; moving = false; open = free } else { tapped = now; work.browse(item) }
            }, Modifier.weight(1f).height(34.dp), lit = item.id in work.browsed, hint = item.name) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(when (item.kind) { "body" -> "block"; "svg" -> "importsvg"; "canvas" -> "picture"; else -> item.kind }, c.dim, c.accent, 17.dp)
                    Label(item.name, Modifier.weight(1f).padding(start = 6.dp, end = 6.dp), color = if (work.seen(item)) c.text else c.dim)
                    Paint.read(item.paint)?.let { Spacer(Modifier.padding(end = 10.dp).size(11.dp).background(Color(0xFF000000.toInt() or it.shown), CircleShape).border(1.dp, c.line, CircleShape)) }
                }
            }
        }
        MenuPopup(open, { open = false }) {
            fun act(command: String, done: String) { open = false; work.arrange(command, done) }
            if (moving) {
                PictureItem(tr("Top of the browser"), true, "up") { act("in ${item.id} -", tr("Moved")) }
                for (g in all) if (g.id != item.id && (g.kind == "component" || g.kind == "folder" && item.kind != "folder")) PictureItem(g.name, true, g.kind) { act("in ${item.id} ${g.id}", tr("Moved to {0}", g.name)) }
                return@MenuPopup
            }
            PictureItem(tr("Rename…"), true, "edit") { open = false; onRename() }
            if (item.kind != "component") PictureItem(tr("Move to…"), all.any { it.id != item.id && (it.kind == "component" || it.kind == "folder" && item.kind != "folder") }, "folder") { moving = true }
            if (item.kind == "plane" || item.kind == "axis" || item.kind == "canvas") PictureItem(tr("Edit…"), work.studio == null, "properties") { open = false; work.editStep(item.step) }
            if (item.kind == "svg") {
                PictureItem(tr("Edit SVG…"), work.studio == null, "importsvg") { open = false; work.editStep(item.step) }
                PictureItem(tr("Turn into Sketch"), work.studio == null, "sketch") { open = false; work.loosen(item.step) }
            }
            if (item.kind == "sketch") PictureItem(tr("Edit Sketch"), work.studio == null, "sketch") { open = false; work.editSketch(item.step) }
            if (item.kind == "folder" || item.kind == "component") PictureItem(tr("Remove, Keep What Is Inside"), true, "close") { act("delete ${item.id}", tr("{0} removed", item.name)) }
        }
    }
}

@Composable
internal fun Rename(old: String, onClose: () -> Unit, title: String = tr("Rename {0}", old), onName: (String) -> Unit) {
    var name by remember { mutableStateOf(old) }
    val first = remember { FocusRequester() }
    fun done() { if (name.trim() == old) onClose() else if (name.isNotBlank()) onName(name.trim()) } // else the name in this language would be kept as one that was given
    MessageBox(title, onClose) {
        Column {
            TextBox(name, { name = it.take(60) }, tr("New name"), Modifier.fillMaxWidth().focusRequester(first), tr("Name"), {}, ::done, letters = true)
            Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                DialogButton("OK", ::done, primary = true, enabled = name.isNotBlank())
                DialogButton(tr("Cancel"), onClose)
            }
        }
        LaunchedEffect(Unit) { first.requestFocus() }
    }
}

@Composable
private fun Entry(depth: Int, glyph: String, name: String, visible: Boolean = true, onToggle: (() -> Unit)? = null) {
    val c = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(if (depth == 0) 10.dp else 26.dp))
        if (onToggle != null) IconButton(if (visible) "eye" else "eyeoff", tr("Show or hide {0}", name), onToggle, size = 32.dp)
        Glyph(glyph, c.dim, c.accent, 17.dp)
        Label(name, Modifier.padding(start = 6.dp, end = 6.dp), bold = depth == 0)
    }
}
