package io.github.g4uc.tabcad.kt

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlinx.coroutines.Job

/** How a part is printed and what pushes on it; kept in the settings as text. [push] is where the force goes, in the axes of the part, so it stays with the part when that is turned; it belongs to one part and is not kept. The numbers of material and infill are places in the lists of core/print/Study.cpp. */
data class PrintSetup(val material: Int = 0, val infill: Int = 0, val walls: Int = 3, val layer: Double = 0.2, val density: Int = 20, val force: String = "50", val unit: String = "N", val push: List<Double> = listOf(0.0, 0.0, -1.0), val nozzle: Double = 0.4) {
    /** The force in N, or 0 when what is typed is no number above zero */
    val newtons get() = (Form.number(force) ?: 0.0).coerceIn(0.0, 1e7) * (UNITS.first { it.first == unit }.second)
    fun values() = doubleArrayOf(material.toDouble(), infill.toDouble(), walls.toDouble(), layer, density / 100.0, newtons) + push + (nozzle + 0.02) // a line is a little wider than the nozzle
    override fun toString() = "$material $infill $walls $layer $density $force $unit 0 $nozzle"
    /** Another nozzle has other layers: it begins with its usual one, half as high as the nozzle is wide. */
    fun withNozzle(to: Double) = if (to == nozzle) this else copy(nozzle = to, layer = NOZZLES.getValue(to).minBy { abs(it - to / 2) })
    companion object {
        val MATERIALS = listOf("PLA", "PETG", "ABS", "ASA", "PA-CF", "TPU")
        val INFILLS = listOf("Gyroid", "Grid", "Cubic", "Honeycomb", "Triangles", "Lines")
        /** The layers for every nozzle, in mm */
        val NOZZLES = mapOf(0.2 to listOf(0.06, 0.08, 0.1, 0.12, 0.14), 0.4 to listOf(0.08, 0.12, 0.16, 0.2, 0.24, 0.28), 0.6 to listOf(0.18, 0.24, 0.3, 0.36, 0.42), 0.8 to listOf(0.24, 0.32, 0.4, 0.48, 0.56))
        val WALLS = listOf(2, 3, 4, 6)
        const val GRAVITY = 9.80665
        val UNITS = listOf("N" to 1.0, "g" to GRAVITY / 1000, "kg" to GRAVITY)
        /** Where the force comes from, as the part lies on the plate and as the cube says it: name, icon, direction */
        val WAYS = listOf(Triple("From above", "pushtop", listOf(0.0, 0.0, -1.0)), Triple("From below", "pushbottom", listOf(0.0, 0.0, 1.0)), Triple("From the front", "pushfront", listOf(0.0, 1.0, 0.0)), Triple("From the back", "pushback", listOf(0.0, -1.0, 0.0)),
            Triple("From the left", "pushleft", listOf(1.0, 0.0, 0.0)), Triple("From the right", "pushright", listOf(-1.0, 0.0, 0.0)))
        /** The sides of the part, by the direction from its middle to them on the plate; the places are those of WAYS */
        val SIDES = listOf("Top of the part", "Bottom of the part", "Front of the part", "Back of the part", "Left side of the part", "Right side of the part")
        fun read(text: String?): PrintSetup {
            val w = text?.split(' ')?.takeIf { it.size == 8 || it.size == 9 } ?: return PrintSetup() // without the nozzle in 6.3
            return runCatching {
                val nozzle = w.getOrNull(8)?.toDouble() ?: 0.4
                PrintSetup(w[0].toInt().also { MATERIALS[it] }, w[1].toInt().also { INFILLS[it] }, w[2].toInt().also { require(it in WALLS) }, w[3].toDouble().also { require(it in NOZZLES.getValue(nozzle)) }, w[4].toInt().also { require(it in 5..100) },
                    w[5], w[6].also { u -> UNITS.first { it.first == u } }, nozzle = nozzle).also { require(it.newtons > 0) }
            }.getOrDefault(PrintSetup())
        }
    }
}

/** One orientation: [side] is the one of the part that lies on the plate, or -1 for another face; [supports] in g, [contact] in mm², [holds] in N, [score] from 0 to 1. */
class PrintWay(val key: Int, private val side: Int, val supports: Double, val contact: Double, val high: Double, val holds: Double, val score: Double, private val turn: List<Double>) {
    /** A direction of the part as it is seen while the part lies like this, and back */
    fun seen(d: List<Double>) = List(3) { r -> (0..2).sumOf { turn[r * 3 + it] * d[it] } }
    fun ofPart(d: List<Double>) = List(3) { k -> (0..2).sumOf { turn[it * 3 + k] * d[it] } }
    /** The place in PrintSetup.WAYS of what pushes like [d] in the part, or -1 when that is slanted on the plate */
    fun wayOf(d: List<Double>) = seen(d).let { s -> PrintSetup.WAYS.indexOfFirst { (_, _, w) -> (0..2).sumOf { w[it] * s[it] } > 0.999 } }
    val name get() = if (side in SIDES.indices) tr(SIDES[side]) else tr("Face {0}", key - SIDES.size + 1)
    private companion object { val SIDES = listOf("As modelled", "Upside down", "On the front", "On the back", "On the left side", "On the right side") }
}

/** What the picture of the part shows; the places are those of PrintShow in C++. */
enum class PrintShow { Plain, Stress, Weak, Bend }
/** What a tap on a face means at the moment */
enum class PrintPick { Held, Loaded, Lay }

/** The 3D Print mode of a part: what it bears when it is printed, and how it should lie. [handle] belongs to C++ and is only used on the kernel thread. */
class PrintStudio(val part: Part, val handle: Long, first: PrintSetup) {
    var setup by mutableStateOf(first)
    /** Faces that are held and those that the force pushes on; none = the lowest and the highest ones */
    var held by mutableStateOf(emptyList<Int>())
    var loaded by mutableStateOf(emptyList<Int>())
    var pick by mutableStateOf<PrintPick?>(null)
    var show by mutableStateOf(PrintShow.Plain)
    var supports by mutableStateOf(true)
    var layers by mutableStateOf(false)
    /** The best first */
    var ways by mutableStateOf(emptyList<PrintWay>())
    var chosen by mutableIntStateOf(0) // a key
    var bend by mutableStateOf(0.0) // mm
    var bendMost by mutableStateOf(0.0) // mm, what the last colour stands for
    var grams by mutableStateOf(0.0)
    /** Why there is no result, in the language of the interface */
    var problem by mutableStateOf<String?>(null)
    var working by mutableStateOf(false)
    /** There is room for the table of orientations below the part. */
    var table by mutableStateOf(false)
    var tableOpen by mutableStateOf(true)
    var resultOpen by mutableStateOf(true)
    /** Its picture has been on the screen. */
    var seen by mutableStateOf(false)
    /** The part has been put beside the windows once; from then on the view belongs to the user. */
    var framed = false
    var closed = false // kernel thread only
    /** The calculation that runs, and whether something has changed since it began */
    var job: Job? = null
    var wanted = false
    val now get() = ways.firstOrNull { it.key == chosen }
    val best get() = ways.firstOrNull()
}
