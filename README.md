# TabCAD

A lightweight, open-source CAD app for Android tablets and phones. Draw a sketch with the
pen, pull it into a solid, round its edges, join parts that move, and get a
drawing, a file for the 3D printer or a rendered picture. If you know Fusion 360, the ribbon, the
browser and the timeline will feel familiar.

**[Download the latest APK](https://github.com/G4uc/TabCAD/releases/latest)** ·
[All versions and what is new](https://github.com/G4uc/TabCAD/releases)

| Sketch | Model |
| --- | --- |
| ![Sketch with dimensions](docs/sketch.png) | ![Part with a shell](docs/model.png) |
| **Render** | **Drawing** |
| ![Rendered part](docs/render.png) | ![2D drawing](docs/drawing.png) |

- About 25 MB, no account, no ads, no telemetry, works offline; the internet is used only when you tap Check for Updates
- Made for a pen, but everything also works with fingers only
- Android 10 or newer with a 64-bit processor; made for tablets, works on phones too. Developed on a Galaxy Tab S6 Lite

## Install

1. Open the [latest release](https://github.com/G4uc/TabCAD/releases/latest) on the tablet and download the `.apk` file:
   **`arm64` for Android tablets and phones**. `x86_64` is only for Chromebooks and emulators with an Intel or AMD processor.
2. Tap the download. Android asks once whether the browser may install apps.
3. Tap Install. A newer version is installed over the old one; your files and settings stay.

The files are in `Documents/TabCAD` and remain there even without the app.

## Your first part

1. **Create Sketch**, then tap a plane. The view turns so that you look straight at it.
2. Draw a **Rectangle** and a **Circle** in it. **Dimension** sets exact sizes.
3. Tap the area between them, then **Extrude**. Pull the arrow or enter a distance, and tap OK.
4. Select an edge and tap **Fillet**.
5. Something should be different? Tap the step in the timeline at the bottom and choose Edit. Everything after it follows.

The app shows the same with moving pictures when it starts for the first time, and in Settings under Tutorial.

| What you do | What happens |
| --- | --- |
| Tap | selects a face, edge or area |
| Hold one finger on the screen and tap | selects several |
| Drag with one finger, or beside the part | turns the view |
| Two fingers | move and zoom |
| Pen button, or Commands without a pen | a menu of your own favourite commands around the pen |
| Drag the title of a window | moves it out of the way; a double tap brings it back |
| Tap a side, edge or corner of the cube | looks from there |

## What it can do

**Sketch**
- Line, rectangle, circle, arc, ellipse, polygon, slot, point; trim, fillet, mirror; edges of the body can be projected
- A point divides a line, and trim and offset go only up to it
- Splines through points that can be dragged and dimensioned, open or closed
- Offset: a copy on one side of a curve or a whole outline, or on both, held at its distance by a dimension
- SVG files stay in the browser with their plane, size, place and angle, which can be changed later, or become a sketch
- Bodies are out of the way while you draw; *Show bodies* brings them back
- A window with the ways to draw each shape, such as a circle by its centre, 2 or 3 points, and exact sizes to type in advance
- Text in several fonts or your own ones, to extrude or to engrave; it stands in a frame that can be dimensioned, and can be changed later
- Construction shapes and centrelines; Revolve takes the centreline of a sketch as its axis
- Freehand with a thin or a thick pen: what you draw becomes smooth lines and arcs, thick lines that touch become one
  shape that can be extruded, and an eraser takes any part of it away again without touching the rest of the sketch
- Constraints that are seen as icons, selected and deleted, and dimensions with numbers or expressions; closed areas are found automatically

**Solid**
- Extrude with taper, as a thin wall, or up to a face or plane; revolve, sweep, loft, box; join, cut, intersect or new body
- Holes for metric screws from M3 to M12: clearance, tapped, counterbored or countersunk
- Fillet, chamfer and shell, which also tell the largest value that still works
- Rectangular and circular pattern, mirror, combine, split, move and copy
- Metric threads as real geometry, standard or fine, or with your own number of turns and width of the groove; with a clearance for printing
- Parameters such as `width / 2 + 3 mm`, usable in every value
- Timeline: edit, suppress, delete or insert steps
- Construction planes (offset, at an angle, in the middle, tangent) and axes, for sketches, mirrors and patterns
- Several bodies, with folders and components in the browser that bodies can be dragged into
- Measure, with lengths, diameters and angles written on the part and the perpendicular distance, and a section analysis that looks inside from either side, also along your own planes
- Show Sizes keeps the lengths, radii, areas and angles of what you select on the part, also in focus mode
- Five display styles, from shaded with edges to a wireframe

**Assemble**
- Insert parts from other files and align them by their faces, edges and holes; a changed part can be replaced
- Joints with limits: parts that turn or slide can be driven, linked to each other or stopped by contact
- Ground, rigid groups, interference between parts, a parts list as CSV and an exploded view

**Picture**
- Turns a PNG or JPG picture into outlines for a sketch, after erasing or drawing what is needed
- Or puts the picture on a plane to draw over it

**Render**
- Ten materials for each body, with ready colours or your own from a colour wheel or a hex code
- A section analysis stays in the picture
- Soft light and shadows, six backgrounds, one of them transparent
- Saves the picture to the gallery or shares it

**3D Print**
- Simulates a load on the part, in N, g or kg and from any side: the stress, the weak spots and how the part bends
- Counts with the material, the infill and its percentage, the walls, and nozzles from 0.2 to 0.8 mm with their layer heights
- Compares ways to lay the part, with the supports that each needs and the force that it holds
- It is an estimate; do not rely on it where safety depends on the part

**Drawing and export**
- Aligned views and an isometric one, hidden and centre lines, dimensions; PDF and DXF
- A title block with the fields of EN ISO 7200, each of which can be added or taken away
- 3MF, STL and OBJ, with a check that the model is closed
- A 3D page: one HTML file that turns the part in any browser, also without internet, with a section and a wireframe

**Parts from elsewhere**
- STL, OBJ and 3MF files open as parts that can be changed: flat faces, round holes, pins and cones are found
  again among the triangles. Very detailed or damaged files are shown, but cannot be changed

**Working with it**
- Short instructions with moving pictures at the first start, and again any time in the settings; they follow your pen and your settings
- Two layouts: a timeline at the bottom, or a feature tree at the left with the command beside your part and names such as Extruded Boss/Base;
  in the tree steps are renamed, dragged to another place, and light up with the faces that they made
- Several parts open in tabs, automatic backup, autosave, folders for your files
- A toolbar of your own for every mode and both layouts: drag the tools to where you want them, the others are in menus
- Real Size shows a part as large as it is, on a screen that you calibrate with a ruler or a bank card
- Focus mode with only the part and one bar, and fullscreen without the bars of Android
- A lock that refuses every touch until you tap it again
- Light, dark and high contrast look, really black for OLED displays, with a colour of your own from a colour wheel or a hex code
- English, Slovak, Czech, German and French; the tools are called as in other CAD programs, and the files are the same in every language
- The size of the interface and the colour of the icon can be chosen; for right- and left-handed people

## Files

| | Open | Save or export |
| --- | --- | --- |
| `.tabcad` with timeline, sketches and drawing | yes | yes |
| `.brep` | yes | |
| `.stl`, `.obj`, `.3mf` | yes | yes |
| `.png`, `.jpg` as outlines for a sketch or on a plane, `.svg` as a sketch | yes | |
| `.html`, the 3D page | | yes |
| `.csv` of the parts list | | yes |
| `.pdf`, `.dxf` of the drawing | | yes |
| `.png` of the Render mode | | yes |

## Known issues

- **Android 10:** a start of the app sometimes crashes or leaves an empty screen. Close the app and start it again. Seen in about 4 of 100 starts on an emulator, measured with v6.1 and v6.2; the crashes come from libraries of Android. It has not been tried on a real device with Android 10.

## Ideas and problems

Ideas and problems are
welcome in the [issues](https://github.com/G4uc/TabCAD/issues); please add the version,
which stands at the bottom of the settings. A better word in one of the languages is one line in
[`texts.txt`](app/src/main/assets/texts.txt).

## Source

| Folder | What is in it |
| --- | --- |
| `core/` | geometry, sketches with their solver, timeline, drawings and files; C++17 without any Android code |
| `render/` | 3D view, Render mode, picking and pointer input; C++17 and OpenGL ES 3.0 |
| `app/` | the Android app; Kotlin and Jetpack Compose |
| `texts/` | checks that no translation is missing; the texts are in `app/src/main/assets/texts.txt` |
| `scripts/` | builds OpenCASCADE for Android |

The geometry comes from [OpenCASCADE](https://github.com/Open-Cascade-SAS/OCCT) 7.9 (LGPL-2.1 with exception).
A changed copy of [Delabella](https://github.com/msokalski/delabella) (MIT) makes the triangles of flat faces.

To build the APK, run `scripts/build-occt-android.sh` once for each ABI, then
`gradle :app:assembleRelease` with `TABCAD_OCCT_ROOT` set (it also needs `python3`); the exact steps are in
[`.github/workflows/android.yml`](.github/workflows/android.yml). The core and the 3D view also build on a
Linux PC with `cmake`, OpenCASCADE and Mesa.

## License

The code is under the [GPL-3.0](LICENSE). The name TabCAD and the icon are not: a changed version needs its own
name and icon. The official APK files may be offered only in the releases of this repository and on sites that the author
has approved, not on other app stores, APK websites or mirrors. See [NAME-AND-ICON.md](NAME-AND-ICON.md).

TabCAD is an independent project, not affiliated with any software company.
