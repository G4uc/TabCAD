package io.github.g4uc.tabcad.kt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.FileWindow
import io.github.g4uc.tabcad.kt.Kind
import io.github.g4uc.tabcad.kt.StepInfo
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.TreeRow
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.treeNames
import io.github.g4uc.tabcad.kt.treeRows
import io.github.g4uc.tabcad.kt.treeStyle
import kotlinx.coroutines.launch

/** Every step of the part. The one with the coloured frame is the marker: what comes after it is not built. */
@Composable
fun Timeline(work: Workspace) {
    val c = LocalPalette.current
    val part = work.current
    val now = part?.step ?: 0
    val last = (part?.steps?.size ?: 1) - 1
    val free = part?.canEdit == true && work.sketch == null && work.sheet == null && work.studio == null && work.picture == null
    Column(Modifier.fillMaxWidth().height(BOTTOM_HEIGHT.dp).background(c.panel)) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        if (treeStyle) Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { // the steps are in the tree
            LongLabel(part?.message ?: "", Modifier.weight(1f), 12, c.dim)
            val end = Modifier.widthIn(max = 260.dp)
            Label(work.scene.selection, end, 12)
            if (work.scene.penInfo.isNotEmpty()) Label(work.scene.penInfo, end, 12, c.dim, lines = 2, fit = true)
            Spacer(Modifier.size(1.dp, 24.dp).background(c.line))
            Label(if (work.sheet != null) tr("Editing Drawing") else if (work.sketch != null) tr("Editing Sketch") else tr("Editing Part"), size = 12)
            Spacer(Modifier.size(1.dp, 24.dp).background(c.line))
            Label("MMGS", size = 12)
        } else Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row {
                IconButton("first", tr("Go to the start"), { work.goTo(0) }, enabled = free && now > 0, size = 34.dp)
                IconButton("back", tr("One step back"), { work.goTo(now - 1) }, enabled = free && now > 0, size = 34.dp)
                IconButton("next", tr("One step forward"), { work.goTo(now + 1) }, enabled = free && now < last, size = 34.dp)
                IconButton("last", tr("Go to the end"), { work.goTo(last) }, enabled = free && now < last, size = 34.dp)
            }
            val steps = rememberLazyListState()
            val hidden = if (part?.steps?.firstOrNull()?.kind == "new") 1 else 0 // an empty file is no step of its own
            LaunchedEffect(now) { steps.animateScrollToItem(maxOf(0, now - hidden)) }
            LazyRow(Modifier.weight(1f), steps, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                itemsIndexed(part?.steps.orEmpty().drop(hidden)) { k, step -> (k + hidden).let { i -> StepButton(work, i, step, i == now, i > now, free) } }
            }
            val narrow = LocalConfiguration.current.screenWidthDp < 600 // on a phone what is selected needs its place too
            LongLabel(part?.message ?: "", Modifier.widthIn(max = if (narrow) 150.dp else 330.dp), if (narrow) 11 else 12, c.dim, lines = if (narrow) 2 else 1, fit = narrow)
            Spacer(Modifier.size(1.dp, 24.dp).background(c.line))
            Label(work.scene.selection, size = 12)
            if (work.scene.penInfo.isNotEmpty()) Label(work.scene.penInfo, size = 12, color = c.dim, lines = 2, fit = true)
        }
    }
}

@Composable
private fun StepButton(work: Workspace, i: Int, step: StepInfo, marker: Boolean, later: Boolean, free: Boolean) {
    val c = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val wrong = step.error.isNotEmpty()
    val kind = Kind.of(step.kind)
    val edited = work.form?.step == i || work.sketch?.step == i
    Box {
        Pressable({ open = true }, Modifier.size(40.dp, 38.dp).alpha(if (later || step.suppressed) 0.45f else 1f), free, marker || edited, if (wrong) tr("{0}, has a problem", step.label) else step.label, c.raised, if (wrong) c.warning else if (marker || edited) c.accent else c.line) {
            Glyph(kind?.glyph ?: "block", c.text, if (wrong) c.warning else c.accent, 22.dp)
            if (step.suppressed) Glyph("close", c.warning, c.warning, 34.dp)
            if (wrong) Glyph("warning", c.warning, c.warning, 15.dp, Modifier.align(Alignment.TopEnd))
        }
        StepMenu(work, i, step, marker, later, open) { open = false }
    }
}

/** What can be done with a step */
@Composable
private fun StepMenu(work: Workspace, i: Int, step: StepInfo, marker: Boolean, later: Boolean, open: Boolean, onRename: (() -> Unit)? = null, onClose: () -> Unit) {
    val c = LocalPalette.current
    val wrong = step.error.isNotEmpty()
    val kind = Kind.of(step.kind)
    Box {
        MenuPopup(open, onClose) {
            fun item(action: () -> Unit) = { onClose(); action() }
            Label(step.label, Modifier.padding(14.dp, 8.dp), 13, bold = true)
            if (wrong) Label(step.error, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp), 12, c.warning, lines = 4)
            MenuLine()
            if (step.isSketch) {
                PictureItem(tr("Edit Sketch"), !step.suppressed && !wrong, "sketch", onClick = item { work.editSketch(i) })
                PictureItem(tr("Change Plane…"), true, "offsetplane", onClick = item { work.editStep(i) })
                PictureItem(if (step.visible) tr("Hide Sketch") else tr("Show Sketch"), !step.suppressed && !later, if (step.visible) "eyeoff" else "eye", onClick = item { work.showSketch(i, !step.visible) })
            } else if (kind == Kind.Svg) {
                PictureItem(tr("Edit SVG…"), !step.suppressed, "importsvg", onClick = item { work.editStep(i) })
                PictureItem(tr("Turn into Sketch"), !step.suppressed && !wrong, "sketch", onClick = item { work.loosen(i) })
                PictureItem(if (step.visible) tr("Hide SVG") else tr("Show SVG"), !step.suppressed && !later, if (step.visible) "eyeoff" else "eye", onClick = item { work.showSketch(i, !step.visible) })
            } else if (step.isConstruction) {
                PictureItem(tr("Edit {0}…", kind?.title.orEmpty()), true, "edit", onClick = item { work.editStep(i) })
                PictureItem(if (step.visible) tr("Hide") else tr("Show"), !step.suppressed && !wrong && !later, if (step.visible) "eyeoff" else "eye", onClick = item { work.showSketch(i, !step.visible) })
            } else if (kind != null) PictureItem(if (treeStyle) tr("Edit Feature…") else tr("Edit {0}…", kind.title), true, "edit", onClick = item { work.editStep(i) })
            if (kind == Kind.Insert) PictureItem(tr("Replace Part…"), true, "insert", onClick = item { work.files = FileWindow(null, inserts = true, step = i) })
            if (onRename != null && kind != Kind.Insert) PictureItem(tr("Rename…"), true, "edit", onClick = item(onRename))
            if (!marker) PictureItem(tr("Move Marker Here"), true, "last", onClick = item { work.goTo(i) })
            if (i > 0) {
                PictureItem(if (step.suppressed) tr("Unsuppress") else tr("Suppress"), true, if (step.suppressed) "check" else "eyeoff", onClick = item { work.suppress(i, !step.suppressed) })
                MenuLine()
                PictureItem(tr("Delete"), true, "delete", danger = true, onClick = item { work.delete(i) })
            }
        }
    }
}

/** The steps of the part from top to bottom, for the layout with the tree. The bar below the last one that is built is the marker. */
@Composable
fun FeatureTree(work: Workspace, most: Dp) {
    val c = LocalPalette.current
    val part = work.current ?: return
    val now = part.step
    val free = part.canEdit && work.sketch == null && work.studio == null
    val hidden = if (part.steps.firstOrNull()?.kind == "new") 1 else 0 // an empty file is no step of its own
    val list = rememberLazyListState()
    var opened by remember(part) { mutableStateOf(emptySet<Int>()) } // the steps that show their sketches
    val editing = work.sketch?.step ?: work.form?.step ?: -1
    val rows = remember(part.steps, now, opened, editing) { treeRows(part.steps, now, opened, editing) }
    val end = rows.indexOfLast { it.step == now || it.below && part.steps[it.step].user == now } // the marker is below its sketches
    LaunchedEffect(now, part) { if (now > hidden) list.animateScrollToItem(maxOf(0, rows.indexOfFirst { it.step == now }) + PLANES.size) }
    Row(Modifier.fillMaxWidth().height(34.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph("file", c.dim, c.accent, 17.dp)
        Label(part.name, Modifier.weight(1f).padding(horizontal = 6.dp), bold = true)
    }
    val names = remember(part.steps, Texts.language) { treeNames(part.steps) }
    var renaming by remember(part) { mutableStateOf<StepInfo?>(null) }
    val makers = work.makers
    fun lit(row: TreeRow) = row.step in makers || row.sketches && row.step !in opened && part.steps.indices.any { it in makers && part.steps[it].user == row.step }
    LaunchedEffect(makers, part) { // what is selected in the view comes into sight
        val at = rows.indexOfFirst(::lit)
        if (at < 0) return@LaunchedEffect
        val view = list.layoutInfo
        if (view.visibleItemsInfo.none { it.index == at + PLANES.size && it.offset >= view.viewportStartOffset && it.offset + it.size <= view.viewportEndOffset }) list.animateScrollToItem(maxOf(0, at + PLANES.size - 1))
    }
    var held by remember(part, part.steps) { mutableStateOf<HeldStep?>(null) }
    val now2 by rememberUpdatedState(if (free && !part.busy) rows else emptyList())
    val scope = rememberCoroutineScope()
    val steps by rememberUpdatedState(part.steps)
    val move by rememberUpdatedState { info: StepInfo?, at: Offset ->
        val h = held
        val step = part.steps.indexOf(info).takeIf { it >= 0 } // the steps can change under the finger, as by an undo: then nothing is held any more
        held = if (step == null) null else if (h?.step == step) h.also { it.at = at } else HeldStep(step, at).also { n -> scope.launch { n.room = work.roomOf(step) } }
    }
    val drop by rememberUpdatedState { info: StepInfo, at: Offset ->
        held = null
        val step = part.steps.indexOf(info)
        if (step >= 0) gapAt(list, now2, step, at.y)?.let { (gap, _) -> work.reorder(step, now2.getOrNull(gap)?.step ?: part.steps.size, names[step]) }
        Unit
    }
    Box(Modifier.dragged(list, { at -> rowAt(list, now2, at.y)?.takeIf { !it.below && at.x >= 20.dp.toPx() }?.let { steps.getOrNull(it.step) } }, { list.canScrollForward || list.canScrollBackward }, { s, at -> move(s, at) }, { s, at -> drop(s, at) })) {
    LazyColumn(Modifier.heightIn(max = most), list) {
        items(PLANES) { (id, name) -> PlaneRow(work, id, name, part.canEdit && work.sketch == null && work.studio == null) }
        itemsIndexed(rows, { _, row -> row.step }) { at, row ->
            val i = row.step
            val step = part.steps[i]
            var open by remember { mutableStateOf(false) }
            val wrong = step.error.isNotEmpty()
            val edited = work.form?.step == i || work.sketch?.step == i
            Column {
                Pressable({ open = true; if (i <= now) work.lightUp(i) }, Modifier.fillMaxWidth().height(34.dp).alpha(if (i > now || step.suppressed) 0.45f else 1f), free, edited || lit(row), if (wrong) tr("{0}, has a problem", names[i]) else names[i]) {
                    Row(Modifier.fillMaxWidth().padding(start = if (row.below) 40.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (row.sketches) IconButton(if (i in opened) "down" else "right", tr("Sketches of {0}", names[i]), { opened = if (i in opened) opened - i else opened + i }, size = 20.dp) else Spacer(Modifier.size(20.dp))
                        Glyph(Kind.of(step.kind)?.glyph ?: "block", c.text, if (wrong) c.warning else c.accent, 20.dp)
                        Label(names[i], Modifier.weight(1f).padding(horizontal = 6.dp), color = if (wrong) c.warning else c.text)
                        if (step.suppressed) Glyph("close", c.warning, c.warning, 18.dp, Modifier.padding(end = 8.dp))
                        if (wrong) Glyph("warning", c.warning, c.warning, 17.dp, Modifier.padding(end = 8.dp))
                    }
                    StepMenu(work, i, step, i == now, i > now, open, { renaming = step }) { open = false }
                }
                if (at == end) Spacer(Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(3.dp).background(c.accent))
            }
        }
    }
    held?.let { h ->
        gapAt(list, rows, h.step, h.at.y)?.let { (gap, y) ->
            val before = rows.getOrNull(gap)?.step ?: part.steps.size
            Spacer(Modifier.offset { IntOffset(0, y - 1.dp.roundToPx()) }.fillMaxWidth().padding(horizontal = 6.dp).height(3.dp).background(if (h.room?.let { before in it } == false) c.warning else c.accent))
        }
        Lifted(h.at, Kind.of(part.steps[h.step].kind)?.glyph ?: "block", names[h.step])
        val density = LocalDensity.current.density
        LaunchedEffect(h) { // near an edge the list goes on
            while (true) withFrameNanos {
                val y = h.at.y / density
                val high = list.layoutInfo.viewportSize.height / density
                list.dispatchRawDelta(if (y < 20) -5 * density else if (y > high - 20) 5 * density else 0f)
            }
        }
    }
    }
    renaming?.let { step -> Rename(names.getOrElse(part.steps.indexOf(step)) { step.label }, { renaming = null }) { renaming = null; work.arrange("name s${step.id} $it", tr("Renamed")) } }
}

/** A step on its way to another place; [at] is where the finger is in the list, [room] where the part allows it. */
private class HeldStep(val step: Int, at: Offset) { var at by mutableStateOf(at); var room by mutableStateOf<IntRange?>(null) }
private fun rowAt(list: LazyListState, rows: List<TreeRow>, y: Float) = list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.let { rows.getOrNull(it.index - PLANES.size) }
/** Above which row a step would go that is dropped at [y], and where that is in the list; null beside its own place. */
private fun gapAt(list: LazyListState, rows: List<TreeRow>, step: Int, y: Float): Pair<Int, Int>? {
    val seen = list.layoutInfo.visibleItemsInfo.filter { it.index - PLANES.size in rows.indices }
    val last = seen.lastOrNull() ?: return null
    var over = seen.firstOrNull { y < it.offset + it.size / 2 }
    while (over != null && rows[over.index - PLANES.size].below) { val i = over.index; over = seen.firstOrNull { it.index == i + 1 } } // sketches stay with the row above them
    val gap = (over?.index ?: (last.index + 1)) - PLANES.size
    val own = rows.indexOfFirst { it.step == step }
    if (own < 0 || gap == own || gap > own && (own + 1 until gap).all { rows[it].below }) return null
    return gap to (over?.offset ?: (last.offset + last.size))
}

private val PLANES = listOf("p:XZ" to "Front Plane", "p:XY" to "Top Plane", "p:YZ" to "Right Plane")

@Composable
private fun PlaneRow(work: Workspace, id: String, name: String, free: Boolean) {
    val c = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Pressable({ if (work.form != null) work.usePlane(id) else open = true }, Modifier.fillMaxWidth().height(30.dp), free, hint = tr(name)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph("offsetplane", c.dim, c.accent, 18.dp)
            Label(tr(name), Modifier.weight(1f).padding(horizontal = 6.dp))
        }
        MenuPopup(open, { open = false }) { PictureItem(tr("Sketch"), free, "sketch") { open = false; work.usePlane(id) } }
    }
}
