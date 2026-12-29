package io.github.g4uc.tabcad.kt

import android.content.Context

/**
 * What is new in every version since 6.1, for the window that opens after an update. texts/check.py stops the build when
 * the version that is built has no entry here. The newest one is the first, each tells only what is new against the one before it.
 */
object News {
    private val all get() = listOf(
        "6.2.1" to listOf(
            tr("Extruding a face with a thread standing on it takes a fraction of the time."),
            tr("Joining and cutting beside a thread no longer fails once in a while."),
            tr("Split Body also divides a large part with a thread."),
            tr("The large button at the left keeps its size on an upright phone.")),
        "6.2" to listOf(
            tr("New: Hole, for screws from M3 to M12, clear, tapped, counterbored or countersunk."),
            tr("Extrude goes up to a face or a plane, and can make a thin wall along the outline."),
            tr("In the layout Feature tree a step is renamed and dragged to another place, and it lights up with the faces that it made."),
            tr("Wireframe shows only the edges."),
            tr("Focus mode, the last button below the view, leaves only the part and that bar."),
            tr("The house beside the cube shows the part in its real size when the screen has room for it."),
            tr("Settings, Theme has Fullscreen: the bars of Android go, the time and the battery stay."),
            tr("Measure writes lengths, diameters and angles on the part, and gives the perpendicular distance."),
            tr("A hint that is cut off opens whole when you tap it."),
            tr("Fillet in a sketch keeps the corners that you tap selected, so that you can choose their radius."),
            tr("Freehand no longer draws a small circle over a mark such as the one in ť or č."),
            tr("Extruding through a complicated part takes about half the time.")),
        "6.1" to listOf(
            tr("The large button at the left is in every mode, and leads straight to another one without Finish."),
            tr("Sketch, Extrude and the like turn a straight view to an oblique one, so that you see more."),
            tr("A drawing of a complicated part is ready several times sooner, also after the part has changed."),
            tr("Render shows its finished picture sooner on a fast device."),
            tr("The names that you give to bodies, folders and components are not translated any more."),
            tr("Calibration has the button Save, for a scale that is right from the start."),
            tr("After every update this window shows what is new.")))

    /** The versions after [seen] up to [now], each with its changes. The app does not know what was [seen] before 6.1: null. */
    fun since(seen: String?, now: String) = all.filter { (version, _) -> (seen == null || Updates.isNewer(version, seen)) && !Updates.isNewer(version, now) }

    fun version(context: Context) = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
}
