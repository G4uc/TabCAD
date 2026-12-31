package io.github.g4uc.tabcad.kt.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.g4uc.tabcad.kt.Bench
import io.github.g4uc.tabcad.kt.Choice
import io.github.g4uc.tabcad.kt.Command
import io.github.g4uc.tabcad.kt.Form
import io.github.g4uc.tabcad.kt.Format
import io.github.g4uc.tabcad.kt.JointInfo
import io.github.g4uc.tabcad.kt.Output
import io.github.g4uc.tabcad.kt.Size
import io.github.g4uc.tabcad.kt.Texts
import io.github.g4uc.tabcad.kt.Workspace
import io.github.g4uc.tabcad.kt.core
import io.github.g4uc.tabcad.kt.tr
import io.github.g4uc.tabcad.kt.treeNames
import io.github.g4uc.tabcad.kt.treeNote
import io.github.g4uc.tabcad.kt.treeStyle

/** The windows of the Assemble tab that are not about one step of the timeline. */
@Composable
fun BenchWindow(work: Workspace, bench: Bench, actions: Actions, modifier: Modifier) {
    BackHandler { work.closeBench() }
    key(bench) {
        Panel(modifier.width(286.dp)) {
            Heading(bench.tool.title.uppercase())
            if (!bench.ready) Note(tr("Working…"))
            else when (bench.tool) {
                Command.DriveJoints -> Drive(work, bench)
                Command.MotionLink -> Link(work, bench)
                Command.Interference -> Interference(work, bench)
                Command.PartsList -> PartsList(work, bench, actions)
                Command.MassProperties -> Mass(work, bench)
                Command.Configurations -> Configurations(work, bench)
                else -> Exploded(work, bench)
            }
        }
    }
}

@Composable
private fun Note(text: String) = Label(text, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 11, LocalPalette.current.dim, lines = 4)

private fun Workspace.nameOf(made: String) = current?.nameOf(made) ?: made
/** The names of the steps with joints, as the timeline or the tree shows them */
private fun Workspace.nameOf(joint: JointInfo) = (if (treeStyle) current?.steps?.let(::treeNames)?.getOrNull(joint.step) else null) ?: joint.label
private fun choice(work: Workspace, key: String, label: String, joints: List<JointInfo>) = Choice(key, label, joints.map { "${it.step}" to work.nameOf(it) })

@Composable
private fun ColumnScope.Drive(work: Workspace, bench: Bench) {
    val c = LocalPalette.current
    val focus = LocalFocusManager.current
    val joint = bench.joint
    Scrolled(480.dp) {
        ChoiceRow(choice(work, "joint", "Joint", bench.joints), "${bench.first}") { focus.clearFocus(); bench.first = it.toInt(); work.driveTo(null) }
        val leader = bench.joints.firstOrNull { it.step == joint?.leader }
        if (joint != null) key(joint) {
            for (m in joint.free) {
                val text = bench.values[m.key] ?: Format.number(m.value)
                val now = Form.number(text)
                Slider((now ?: m.value).toFloat().coerceIn(m.low.toFloat(), m.high.toFloat()), m.low.toFloat()..m.high.toFloat(), tr("{0} position", m.name), middle = 0f.coerceIn(m.low.toFloat(), m.high.toFloat())) {
                    val whole = if (m.angle || m.high - m.low > 20) Math.round(it).toDouble() else Math.round(it * 10) / 10.0
                    bench.values[m.key] = Format.number(whole.coerceIn(m.low, m.high))
                    work.driveTo(joint)
                }
                ValueRow(Size(m.key, m.name, "0", if (m.angle) 15.0 else 1.0, if (m.angle) "°" else "mm", flips = true), text, emptyList(), null, now == null || bench.error != null, { focus.clearFocus() }) { bench.values[m.key] = it; work.driveTo(joint) }
            }
        }
        val error = bench.error
        if (error != null) Label(core(error), Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 12, c.warning, lines = 4)
        else if (bench.contact) Label(tr("Stopped where parts of a contact set touch."), Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 12, c.accent, lines = 2)
        else Note(if (leader != null) treeNote(tr("Its first motion follows {0}. Drive that joint to move both.", work.nameOf(leader))) else tr("Pull a slider. OK keeps the new place, Cancel puts everything back."))
    }
    Buttons {
        DialogButton("OK", { focus.clearFocus(); work.keepDrive() }, primary = true, enabled = joint != null && bench.error == null && bench.values.values.all { Form.number(it) != null })
        DialogButton(tr("Cancel"), { work.closeBench() })
    }
}

@Composable
private fun ColumnScope.Link(work: Workspace, bench: Bench) {
    val focus = LocalFocusManager.current
    val first = bench.joint
    val second = bench.joints.firstOrNull { it.step == bench.second }
    val linked = first != null && second != null && (first.leader == second.step || second.leader == first.step)
    Scrolled {
        ChoiceRow(choice(work, "first", "Joint 1", bench.joints), "${bench.first}") { bench.first = it.toInt(); bench.readLink() }
        if (first != null) ValueRow(Size("a", if (first.moves[0].angle) "Turns by" else "Goes by", "1", 1.0, if (first.moves[0].angle) "°" else "mm", flips = true), bench.a, emptyList(), null, Form.number(bench.a).let { it == null || it == 0.0 }, { focus.clearFocus() }) { bench.a = it }
        ChoiceRow(choice(work, "second", "Joint 2", bench.joints), "${bench.second}") { bench.second = it.toInt(); bench.readLink() }
        if (second != null) ValueRow(second.moves[0].angle.let { Size("b", if (it) "Turns by" else "Goes by", "1", 1.0, if (it) "°" else "mm", flips = true) }, bench.b, emptyList(), null, Form.number(bench.b).let { it == null || it == 0.0 }, { focus.clearFocus() }) { bench.b = it }
        val error = bench.error
        if (error != null) Label(core(error), Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 12, LocalPalette.current.warning, lines = 4)
        else Note(if (linked) tr("These two are linked. OK changes how far they go.") else treeNote(tr("While one joint moves by the first number, the other one does by the second. A minus turns the direction. The later joint follows the earlier one.")))
    }
    Buttons {
        DialogButton("OK", { focus.clearFocus(); work.keepLink(false) }, primary = true, enabled = first != null && second != null && first !== second && listOf(bench.a, bench.b).all { (Form.number(it) ?: 0.0) != 0.0 })
        if (linked) DialogButton(tr("Unlink"), { work.keepLink(true) })
        DialogButton(tr("Cancel"), { work.closeBench() })
    }
}

@Composable
private fun ColumnScope.Interference(work: Workspace, bench: Bench) {
    val c = LocalPalette.current
    Scrolled(430.dp) {
        for (r in bench.rows) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), Arrangement.SpaceBetween) {
            Label(tr("{0} and {1}", work.nameOf(r[0]), work.nameOf(r[1])), Modifier.weight(1f), lines = 2)
            Label(Texts.typed("${Format.number(r[2].toDoubleOrNull() ?: 0.0)} mm³"), Modifier.padding(start = 8.dp), color = c.warning, bold = true)
        }
        Note(if (bench.rows.isEmpty()) tr("No parts are in each other.") else tr("What these parts have in common is marked in the view."))
    }
    Buttons { DialogButton(tr("Close"), { work.closeBench() }, primary = true) }
}

@Composable
private fun ColumnScope.PartsList(work: Workspace, bench: Bench, actions: Actions) {
    val c = LocalPalette.current
    val part = work.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(c.raised).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Label(tr("Part"), Modifier.weight(1f), 11, c.dim)
        Label(tr("Quantity"), size = 11, color = c.dim)
    }
    Scrolled(430.dp) {
        for (r in bench.rows) {
            val inside = '.' in r[0]
            Row(Modifier.fillMaxWidth().padding(start = if (inside) 28.dp else 12.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(r[0], Modifier.width(if (inside) 36.dp else 24.dp), color = c.dim)
                Column(Modifier.weight(1f)) {
                    Label(part?.nameOf(r[1]) ?: r[1], bold = !inside)
                    Label(Texts.typed("${Format.number(r[3].toDoubleOrNull() ?: 0.0)} mm³") + if (r[4].isEmpty()) "" else ", ${core(r[4])}", size = 11, color = c.dim)
                }
                Label(r[2], Modifier.width(40.dp), bold = true, align = TextAlign.End)
            }
        }
        Note(if (bench.rows.isEmpty()) tr("Nothing is shown.") else tr("Equal parts are counted together. Hidden ones are left out."))
    }
    Buttons {
        DialogButton(tr("Save CSV…"), { part?.let { actions.export(it, Output.Csv) } }, enabled = bench.rows.isNotEmpty() && part?.busy == false)
        DialogButton(tr("Close"), { work.closeBench() }, primary = true)
    }
}

/** Grams for a cubic centimetre */
private val DENSITIES = listOf("1.24" to "PLA", "1.27" to "PETG", "1.04" to "ABS", "1.21" to "TPU", "1.14" to "Nylon", "2.7" to "Aluminium", "7.85" to "Steel", "8.5" to "Brass", "8.96" to "Copper", "0.65" to "Wood", "own" to "Own Density")

@Composable
private fun ColumnScope.Mass(work: Workspace, bench: Bench) {
    val focus = LocalFocusManager.current
    val m = bench.mass
    val material = bench.values["material"] ?: DENSITIES[0].first
    val own = bench.values["density"] ?: "1"
    val density = if (material == "own") Form.number(own)?.takeIf { it > 0 } else material.toDouble()
    @Composable fun Line(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), Arrangement.SpaceBetween) {
        Label(name, color = LocalPalette.current.dim)
        Label(value, Modifier.weight(1f).padding(start = 8.dp), bold = true, lines = 3, align = TextAlign.End) // on a phone each of three numbers may need its own line
    }
    Scrolled(480.dp) {
        if (m.isEmpty()) { Note(tr("Nothing is shown.")); return@Scrolled }
        ChoiceRow(Choice("material", "Material", DENSITIES), material) { focus.clearFocus(); bench.values["material"] = it }
        if (material == "own") ValueRow(Size("density", "Density", "1", 0.1, "g/cm³"), own, emptyList(), null, density == null, { focus.clearFocus() }) { bench.values["density"] = it }
        fun number(v: Double) = Texts.typed(Format.number(v))
        if (density != null) (m[0] / 1000 * density).let { Line(tr("Mass"), if (it < 1000) "${number(it)} g" else "${number(it / 1000)} kg") }
        Line(tr("Volume"), if (m[0] < 1e6) "${number(m[0])} mm³" else "${number(m[0] / 1000)} cm³")
        Line(tr("Surface"), "${number(m[1])} mm²")
        Line(tr("Center of mass"), listOf(m[2], m[3], m[4]).joinToString("; ", transform = ::number) + " mm")
        Line(tr("Size"), listOf(m[5], m[6], m[7]).joinToString(" × ", transform = ::number) + " mm")
        if (density != null) Line(tr("Moments of inertia"), listOf(m[8], m[9], m[10]).joinToString("; ") { number(it / 1000 * density / 100) } + " g·cm²")
        Note(if (bench.of) tr("Of the selected bodies.") else tr("Of all bodies that are shown. Select faces first to weigh only their bodies."))
    }
    Buttons { DialogButton(tr("Close"), { work.closeBench() }, primary = true) }
}

@Composable
private fun ColumnScope.Configurations(work: Workspace, bench: Bench) {
    val c = LocalPalette.current
    val part = work.current ?: return
    var naming by remember { mutableStateOf<Int?>(null) } // 0 is a new one
    Scrolled(430.dp) {
        for (config in part.configs) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Pressable({ if (!config.used) work.configure("use ${config.nr}", tr("{0} is used", config.name)) }, Modifier.weight(1f).height(36.dp), part.canEdit, config.used, tr("Use {0}", config.name), border = if (config.used) c.accent else c.line) {
                Label(config.name, Modifier.fillMaxWidth().padding(horizontal = 10.dp), bold = config.used)
            }
            IconButton("edit", tr("Rename {0}", config.name), { naming = config.nr }, enabled = part.canEdit, size = 34.dp)
            IconButton("delete", tr("Delete {0}", config.name), { work.configure("delete ${config.nr}", tr("Configuration deleted")) }, enabled = part.canEdit && !config.used, size = 34.dp)
        }
        bench.error?.let { Label(core(it), Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), 12, c.warning, lines = 4) }
        Note(tr("Each configuration keeps its own values of the parameters and its own suppressed steps. Add one, then change them: the others stay as they are."))
    }
    Buttons {
        DialogButton(tr("Add…"), { naming = 0 }, enabled = part.canEdit)
        DialogButton(tr("Close"), { work.closeBench() }, primary = true)
    }
    naming?.let { nr -> Rename(part.configs.firstOrNull { it.nr == nr }?.name.orEmpty(), { naming = null }) { naming = null; work.configure(if (nr == 0) "add $it" else "name $nr $it", if (nr == 0) tr("{0} is used", it) else tr("Renamed")) } }
}

@Composable
private fun ColumnScope.Exploded(work: Workspace, bench: Bench) {
    Scrolled {
        Slider(bench.apart, 0f..2f, tr("Distance of the parts")) { bench.apart = it; work.explodeTo() }
        Note(tr("Only for looking, the parts stay where they are. A component goes as a whole."))
    }
    Buttons {
        DialogButton(tr("Fit"), { work.scene.fit() })
        DialogButton(tr("Close"), { work.closeBench() }, primary = true)
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
