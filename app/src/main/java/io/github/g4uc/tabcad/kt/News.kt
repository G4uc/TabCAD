package io.github.g4uc.tabcad.kt

import android.content.Context

/**
 * What is new in every version since 6.1, for the window that opens after an update. texts/check.py stops the build when
 * the version that is built has no entry here. The newest one is the first, each tells only what is new against the one before it.
 */
object News {
    private val all get() = listOf(
        "6.4.3" to listOf(
            tr("Projected edges stay reliable: a sketch keeps them when the part changes, and round faces no longer add a line where there is no edge."),
            tr("A sketch tells you when an outline that a later step needs is gone.")),
        "6.4.2" to listOf(
            tr("Project in a sketch takes whole bodies and round edges: a tilted circle becomes an ellipse, other curves a spline."),
            tr("Select faces at different heights before Create Sketch, and the sketch leans through their middles.")),
        "6.4.1" to listOf(
            tr("A sketch on a face also takes the outlines of the other faces at the same height, so you can draw over all of them."),
            tr("In a sketch, Project also takes a whole face: tap it for all of its edges."),
            tr("When you pull a size below zero, its arrow points the way of the cut.")),
        "6.4" to listOf(
            tr("Rectangular Pattern, Circular Pattern and Mirror also copy features: tap a hole or an extrusion instead of a body."),
            tr("New: Draft leans faces by an angle, and Rib makes a supporting wall from one line of a sketch."),
            tr("New: Mass Properties shows the mass, the volume, the surface and the center of mass for a material."),
            tr("New: Configurations keep several sizes of one part, each with its own parameters and suppressed steps."),
            tr("In the layout Feature tree, a tapped face has a small menu: edit, suppress, sketch on it, look straight at it."),
            tr("The tree has a search and folders, and its marker can be dragged."),
            tr("The view bar hides or shows all planes, axes and sketches at once."),
            tr("New: Plane Through Two Lines, for lines or edges that are parallel or cross each other."),
            tr("Bodies stay in sight while you draw a sketch, and the eye in the browser hides and shows each of them. A sketch with nothing drawn in it is not kept."),
            tr("Rest the mouse or the pen above a tool to read what it does."),
            tr("Measure draws the distance of two items also in steps along X, Y and Z, right on the part. For two holes it goes from center to center.")),
        "6.3.1" to listOf(
            tr("The pane of the layout Feature tree can be hidden and made wider or narrower."),
            tr("The menu around the pen has icons. Rest the pen above one, or hold a finger on it, to read its name."),
            tr("Settings have a gear as their icon."),
            tr("3D Print knows nozzles of 0.2, 0.4, 0.6 and 0.8 mm, each with its own layers."),
            tr("Windows like Extrude and 3D Print hide into the side with the arrow in their heading, and keep their size when you move them."),
            tr("In 3D Print the direction of the force is what you see, also when the part is turned."),
            tr("The bar of the view has Display Style: shaded with or without edges, hidden lines removed or visible, and wireframe."),
            tr("An arrow at the end of the toolbar shows that there are more tools, such as Offset in a sketch."),
            tr("In a number, one tap puts the cursor where you tap and two taps select the number up to the next sign. The keypad moves by its grip."),
            tr("In a sketch, a point divides a line into two, Offset and Trim go up to the point, and a point near a corner goes right into it."),
            tr("The constraints of selected lines are in the window of the sketch, where you can delete them. A new one is confirmed for a moment."),
            tr("Show Sizes keeps the lengths, radii, areas and angles of what you select on the part, also in focus mode. Add it to the view bar in Settings."),
            tr("Scrolling a window over a slider no longer changes its value.")),
        "6.3" to listOf(
            tr("New: 3D Print shows how much force a print holds and where it breaks, for the material, the infill, the layers and the walls."),
            tr("3D Print compares ways to lay the part: the supports that each needs and the force that it holds."),
            tr("Export is in the menu of modes, with STL, 3MF, OBJ and a 3D page that opens in any browser."),
            tr("The lock below the view refuses every touch until you tap it again."),
            tr("Settings, Toolbar also arranges the bar below the view."),
            tr("A picture becomes straight lines with sharp corners, and arcs only where it is round. That suits QR codes, logos and letters.")),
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
