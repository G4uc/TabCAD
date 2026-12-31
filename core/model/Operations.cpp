#include "Operations.h"
#include "Shell.h"
#include "Taper.h"
#include "Thread.h"
#include "core/kernel/Fillet.h"
#include "core/sketch/Bent.h"
#include <list>
#include <memory>
#include <ElSLib.hxx>
#include <BRepTopAdaptor_FClass2d.hxx>
#include <BRepAdaptor_Curve.hxx>
#include <BRepAdaptor_Surface.hxx>
#include <BRepAlgoAPI_BuilderAlgo.hxx>
#include <BRepAlgoAPI_Common.hxx>
#include <BRepAlgoAPI_Cut.hxx>
#include <BRepAlgoAPI_Fuse.hxx>
#include <BRepAlgoAPI_Splitter.hxx>
#include <BRepBndLib.hxx>
#include <BRepBuilderAPI_Copy.hxx>
#include <BRepBuilderAPI_MakeEdge.hxx>
#include <BRepBuilderAPI_MakeFace.hxx>
#include <BRepBuilderAPI_MakeVertex.hxx>
#include <BRepBuilderAPI_MakeWire.hxx>
#include <BRepBuilderAPI_Transform.hxx>
#include <BRepClass3d_SolidClassifier.hxx>
#include <BRepExtrema_DistShapeShape.hxx>
#include <BRepFilletAPI_MakeChamfer.hxx>
#include <BRepGProp.hxx>
#include <BRepOffsetAPI_DraftAngle.hxx>
#include <BRepOffsetAPI_MakePipeShell.hxx>
#include <BRepOffsetAPI_MakeThickSolid.hxx>
#include <BRepOffsetAPI_ThruSections.hxx>
#include <BRepPrimAPI_MakeCylinder.hxx>
#include <BRepPrimAPI_MakePrism.hxx>
#include <BRepPrimAPI_MakeRevol.hxx>
#include <BRepTools.hxx>
#include <BRepTools_History.hxx>
#include <BRepTools_ReShape.hxx>
#include <BRepTools_WireExplorer.hxx>
#include <BRep_Builder.hxx>
#include <BRep_Tool.hxx>
#include <Bnd_Box.hxx>
#include <BRepGProp_Domain.hxx>
#include <BRepGProp_Face.hxx>
#include <BRepGProp_Vinert.hxx>
#include <IntCurvesFace_ShapeIntersector.hxx>
#include <OSD_Parallel.hxx>
#include <atomic>
#include <GProp_GProps.hxx>
#include <Geom_BSplineCurve.hxx>
#include <Geom_BSplineSurface.hxx>
#include <Geom_Surface.hxx>
#include <Geom2d_Curve.hxx>
#include <TopLoc_Location.hxx>
#include <Geom_Circle.hxx>
#include <Geom_Ellipse.hxx>
#include <TColStd_Array1OfInteger.hxx>
#include <TColStd_Array1OfReal.hxx>
#include <TColgp_Array1OfPnt.hxx>
#include <ShapeUpgrade_UnifySameDomain.hxx>
#include <Standard_Failure.hxx>
#include <TopExp.hxx>
#include <TopExp_Explorer.hxx>
#include <TopoDS.hxx>
#include <TopoDS_Compound.hxx>
#include <TopoDS_Iterator.hxx>
#include <TopoDS_Solid.hxx>
#include <TopoDS_Shell.hxx>
#include <TopTools_IndexedDataMapOfShapeListOfShape.hxx>
#include <ShapeFix_Face.hxx>
#include <TopoDS_Wire.hxx>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <gp_Ax3.hxx>
#include <gp_Circ.hxx>
#include <gp_Cylinder.hxx>
#include <gp_Cone.hxx>
#include <gp_Lin.hxx>
#include <gp_Pln.hxx>
#include <gp_Torus.hxx>
#include <map>

namespace tabcad {
namespace {
constexpr double kPi = 3.14159265358979323846;
Outcome failed(const std::string& why) { return {{}, why}; }

struct Solid { TopoDS_Shape shape; FaceNames names; };

// Runs an operation; whatever the kernel throws becomes `sorry`.
template <class F> Outcome guarded(const char* sorry, F f) {
    try { return f(); } catch (const Standard_Failure&) { return failed(sorry); }
}
gp_Pnt centreOf(const TopoDS_Shape& s) {
    GProp_GProps p;
    BRepGProp::VolumeProperties(s, p);
    return p.CentreOfMass();
}
// `volume` is what was found out about it on the way
bool sound(const TopoDS_Shape& s, double* volume = nullptr) {
    if (s.IsNull() || !wellFormed(s)) return false;
    const double v = volumeOf(s);
    if (volume) *volume = v;
    return v > 1e-9;
}

// Small ones are quicker on one core, and then the others have time for the screen. A face of a thread is as much work as many flat ones.
bool large(const TopTools_ListOfShape& shapes) {
    int work = 0;
    TopLoc_Location at;
    for (const auto& s : shapes) for (TopExp_Explorer f(s, TopAbs_FACE); f.More(); f.Next()) {
        const Handle(Geom_Surface)& on = BRep_Tool::Surface(TopoDS::Face(f.Current()), at); // a face of a file may have only triangles
        work += !on.IsNull() && on->IsKind(STANDARD_TYPE(Geom_BSplineSurface)) ? 10 : 1;
        if (work > 60) return true;
    }
    return false;
}
// With several cores the kernel shares its work out differently each time, and once in a while beside a thread that ends in a shape that is not whole.
// `once` says whether it went well. One core always goes the same way.
template <class F> bool surely(bool cores, F once) {
    if (cores) try { if (once(true)) return true; } catch (const Standard_Failure&) {}
    return once(false);
}

// The kernel looks again and again whether a solid is inside out. Its volume, which is known, says it too.
template <class Op> void trust(Op& op, const TopTools_ListOfShape& a, const TopTools_ListOfShape& b) {
    for (const auto* l : {&a, &b}) for (const auto& s : *l) for (TopExp_Explorer x(s, TopAbs_SOLID); x.More(); x.Next()) if (!(volumeOf(x.Current()) > 0)) return;
    op.SetCheckInverted(Standard_False);
}

template <class Op> void follow(Op& op, const Body& from, FaceNames& to) {
    TopTools_IndexedMapOfShape faces;
    TopExp::MapShapes(from.shape, TopAbs_FACE, faces);
    for (int i = 1; i <= faces.Extent(); ++i) {
        const auto& changed = op.Modified(faces(i));
        if (changed.IsEmpty()) { if (!op.IsDeleted(faces(i))) to.set(faces(i), from.names[size_t(i - 1)]); }
        else for (const auto& f : changed) to.set(f, from.names[size_t(i - 1)]);
    }
}
// Joins faces that continue each other, but keeps every edge that was in the body before.
// Edges of `loose` may go too.
TopoDS_Shape merged(const TopoDS_Shape& shape, const Body& before, FaceNames& names, const TopoDS_Shape& loose = {}, double volume = 0) { // `volume` of the shape, if it is known
    try {
        ShapeUpgrade_UnifySameDomain unify(shape, Standard_True, Standard_True, Standard_False);
        TopTools_IndexedMapOfShape edges, old, may;
        if (!loose.IsNull()) TopExp::MapShapes(loose, TopAbs_EDGE, may);
        TopExp::MapShapes(shape, TopAbs_EDGE, edges);
        if (!before.empty()) TopExp::MapShapes(before.shape, TopAbs_EDGE, old);
        for (int i = 1; i <= edges.Extent(); ++i) if (old.Contains(edges(i)) && !may.Contains(edges(i))) unify.KeepShape(edges(i));
        // Walls made of straight lines are never one with their neighbour, and the kernel can crash when it tries.
        for (TopExp_Explorer f(shape, TopAbs_FACE); f.More(); f.Next()) if (BRepAdaptor_Surface(TopoDS::Face(f.Current())).GetType() == GeomAbs_BSplineSurface)
            for (TopExp_Explorer e(f.Current(), TopAbs_EDGE); e.More(); e.Next()) unify.KeepShape(e.Current());
        unify.Build();
        const TopoDS_Shape result = unify.Shape();
        if (result.IsNull() || result.IsSame(shape)) return shape; // there was nothing to join
        if (volume == 0) volume = volumeOf(shape);
        if (!wellFormed(result) || std::abs(volumeOf(result) - volume) > 1e-6 * std::abs(volume)) return shape;
        TopTools_IndexedMapOfShape faces;
        TopExp::MapShapes(shape, TopAbs_FACE, faces);
        std::vector<std::pair<std::string, TopoDS_Shape>> to; // of joined faces the first name in order stays
        for (int i = 1; i <= faces.Extent(); ++i) if (const auto* n = names.find(faces(i))) for (const auto& f : unify.History()->Modified(faces(i))) to.push_back({*n, f});
        std::stable_sort(to.begin(), to.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
        for (const auto& [n, f] : to) names.set(f, n);
        return result;
    } catch (const Standard_Failure&) {
        return shape;
    }
}

// Solids that keep clear of each other need no boolean operation, which takes most of the time while an arrow is pulled.
// `flats`, if there are any, are what the solids were pulled or turned from: those are apart when these are, and that is quicker to see.
bool apart(const std::vector<Solid>& solids, const std::vector<TopoDS_Face>& flats) {
    constexpr double kClear = 1e-4; // far more than the tolerance of any corner
    std::map<std::string, size_t> walls; // areas side by side have a curve of the sketch in common, which is quickly seen
    for (size_t i = 0; i < solids.size(); ++i) for (TopExp_Explorer f(solids[i].shape, TopAbs_FACE); f.More(); f.Next())
        if (const auto* n = solids[i].names.find(f.Current()); n && n->find(":start") == std::string::npos && n->find(":end") == std::string::npos && walls.emplace(*n, i).first->second != i) return false;
    std::vector<Bnd_Box> boxes(solids.size());
    for (size_t i = 0; i < solids.size(); ++i) { BRepBndLib::Add(solids[i].shape, boxes[i], Standard_False); boxes[i].Enlarge(kClear); }
    for (size_t i = 0; i < solids.size(); ++i) for (size_t k = i + 1; k < solids.size(); ++k) {
        if (boxes[i].IsOut(boxes[k])) continue;
        const BRepExtrema_DistShapeShape gap(flats.empty() ? solids[i].shape : flats[i], flats.empty() ? solids[k].shape : flats[k]);
        if (!gap.IsDone() || gap.InnerSolution() || gap.Value() < kClear) return false;
    }
    return true;
}

// Is all of it on this side of the plane, or in it? Only a clear yes counts.
bool under(const TopoDS_Shape& shape, const gp_Pln& plane) {
    const gp_Vec up(plane.Axis().Direction());
    const auto over = [&](const gp_Pnt& p) { return gp_Vec(plane.Location(), p).Dot(up) > 1e-6; };
    TopTools_IndexedMapOfShape corners, edges, faces;
    TopExp::MapShapes(shape, TopAbs_VERTEX, corners);
    for (int i = 1; i <= corners.Extent(); ++i) if (over(BRep_Tool::Pnt(TopoDS::Vertex(corners(i))))) return false;
    TopExp::MapShapes(shape, TopAbs_EDGE, edges);
    for (int i = 1; i <= edges.Extent(); ++i) {
        if (BRep_Tool::Degenerated(TopoDS::Edge(edges(i)))) continue;
        const BRepAdaptor_Curve c(TopoDS::Edge(edges(i)));
        if (c.GetType() == GeomAbs_Line) continue;
        const int parts = c.GetType() == GeomAbs_Circle || c.GetType() == GeomAbs_Ellipse ? 32 : std::min(400, 8 * std::max(4, c.NbKnots()));
        for (int k = 1; k < parts; ++k) if (over(c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * k / parts))) return false;
    }
    TopExp::MapShapes(shape, TopAbs_FACE, faces);
    for (int i = 1; i <= faces.Extent(); ++i) { // between its edges a face can only rise higher where it is level
        const BRepAdaptor_Surface f(TopoDS::Face(faces(i)));
        if (f.GetType() == GeomAbs_Plane) continue;
        if (f.GetType() == GeomAbs_Cylinder && f.Cylinder().Axis().Direction().IsParallel(plane.Axis().Direction(), 1e-9)) continue;
        if (f.GetType() == GeomAbs_Cone && f.Cone().Axis().Direction().IsParallel(plane.Axis().Direction(), 1e-9)) continue;
        for (int a = 0; a <= 8; ++a) for (int b = 0; b <= 8; ++b) {
            gp_Pnt p;
            gp_Vec u, v;
            f.D1(f.FirstUParameter() + (f.LastUParameter() - f.FirstUParameter()) * a / 8, f.FirstVParameter() + (f.LastVParameter() - f.FirstVParameter()) * b / 8, p, u, v);
            const gp_Vec n = u.Crossed(v);
            if (n.Magnitude() < 1e-12 || std::abs(n.Dot(up)) > 0.97 * n.Magnitude()) return false;
        }
    }
    return true;
}

// Puts solids onto the flat faces that they stand on. Only these faces are cut, all others stay as they are, so a thread beside them costs nothing.
// Empty when it is not as simple as that. The part must be under the plane, and the tools over it.
// `twins`: edges of the part and their copies in the tools. Each pair becomes one new edge; the part itself is not changed.
using Twins = std::vector<std::pair<TopoDS_Edge, TopoDS_Edge>>;
TopoDS_Shape stacked(const TopoDS_Shape& oldPart, const TopTools_ListOfShape& oldTools, const gp_Pln& seat, const Twins& twins, const FaceNames& in, const FaceNames& tool, FaceNames& names, TopoDS_Compound& touched) {
    BRep_Builder builder;
    builder.MakeCompound(touched);
    TopoDS_Shape part;
    TopTools_ListOfShape tools;
    FaceNames known;
    {
        TopoDS_Compound before;
        builder.MakeCompound(before);
        builder.Add(before, oldPart);
        TopTools_IndexedMapOfShape own;
        TopExp::MapShapes(oldPart, TopAbs_EDGE, own);
        TopTools_IndexedDataMapOfShapeListOfShape beside;
        for (const auto& t : oldTools) { builder.Add(before, t); TopExp::MapShapesAndAncestors(t, TopAbs_EDGE, TopAbs_FACE, beside); }
        BRepTools_ReShape join;
        TopTools_IndexedMapOfShape corners;
        for (const auto& [a, b] : twins) {
            if (!own.Contains(a) || !beside.Contains(b)) continue;
            const TopoDS_Edge from = TopoDS::Edge(a.Oriented(TopAbs_FORWARD)), copy = TopoDS::Edge(b.Oriented(TopAbs_FORWARD));
            const BRepAdaptor_Curve c(from), d(copy);
            if (std::abs(c.FirstParameter() - d.FirstParameter()) > 1e-9 || std::abs(c.LastParameter() - d.LastParameter()) > 1e-9) return {};
            for (double at : {0., 0.3, 0.7, 1.}) { const double u = c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * at; if (c.Value(u).Distance(d.Value(u)) > 1e-7) return {}; }
            TopoDS_Edge one = TopoDS::Edge(from.EmptyCopied());
            for (TopoDS_Iterator v(from); v.More(); v.Next()) builder.Add(one, v.Value());
            for (const auto& f : beside.FindFromKey(b)) {
                const TopoDS_Face face = TopoDS::Face(f);
                if (BRepAdaptor_Surface(face, Standard_False).GetType() == GeomAbs_Plane) continue;
                double first = 0, last = 0;
                TopLoc_Location at;
                const Handle(Geom2d_Curve) flat = BRep_Tool::CurveOnSurface(copy, face, first, last);
                const Handle(Geom_Surface) on = BRep_Tool::Surface(face, at);
                if (flat.IsNull()) return {};
                builder.UpdateEdge(one, flat, on, at, BRep_Tool::Tolerance(copy));
            }
            TopoDS_Vertex a1, a2, b1, b2;
            TopExp::Vertices(from, a1, a2);
            TopExp::Vertices(copy, b1, b2);
            join.Replace(b1.Oriented(TopAbs_FORWARD), a1.Oriented(TopAbs_FORWARD));
            if (!b2.IsSame(b1)) join.Replace(b2.Oriented(TopAbs_FORWARD), a2.Oriented(TopAbs_FORWARD));
            corners.Add(a1);
            corners.Add(a2);
            join.Replace(from, one);
            join.Replace(copy, one);
        }
        // Edges that end there may go too, as the seam of a round hole that becomes deeper.
        for (int i = 1; i <= own.Extent(); ++i) for (TopoDS_Iterator v(own(i)); v.More(); v.Next()) if (corners.Contains(v.Value())) { builder.Add(touched, own(i)); break; }
        const TopoDS_Shape after = join.Apply(before);
        TopExp_Explorer f(before, TopAbs_FACE), g(after, TopAbs_FACE);
        for (; f.More() && g.More(); f.Next(), g.Next()) {
            const std::string* n = in.find(f.Current());
            if (!n) n = tool.find(f.Current());
            if (n) { known.set(g.Current(), *n); }
        }
        if (f.More() || g.More()) return {};
        TopoDS_Iterator each(after);
        part = each.Value();
        for (each.Next(); each.More(); each.Next()) tools.Append(each.Value());
        if (tools.Extent() != oldTools.Extent()) return {};
    }
    const gp_Dir up = seat.Axis().Direction();
    const auto faces = [&](const TopoDS_Shape& s, const gp_Dir& way) { // the ones in the plane that look this way
        std::vector<TopoDS_Face> found;
        for (TopExp_Explorer f(s, TopAbs_FACE); f.More(); f.Next()) {
            const BRepAdaptor_Surface a(TopoDS::Face(f.Current()), Standard_False);
            if (a.GetType() != GeomAbs_Plane || !a.Plane().Axis().Direction().IsParallel(up, 1e-9) || seat.Distance(a.Plane().Location()) > 1e-6) continue;
            const gp_Dir n = a.Plane().Position().Direct() ? a.Plane().Axis().Direction() : a.Plane().Axis().Direction().Reversed();
            if ((f.Current().Orientation() == TopAbs_REVERSED ? n.Reversed() : n).Dot(way) > 0) found.push_back(TopoDS::Face(f.Current()));
        }
        return found;
    };
    const auto turned = [](const TopoDS_Shape& piece, const TopoDS_Face& like) { // looks where the face looked of which it is a piece
        const auto normal = [](const TopoDS_Face& f) {
            const gp_Pln p = BRepAdaptor_Surface(f, Standard_False).Plane();
            return (p.Position().Direct() != (f.Orientation() == TopAbs_REVERSED)) ? p.Axis().Direction() : p.Axis().Direction().Reversed();
        };
        return normal(TopoDS::Face(piece)).Dot(normal(like)) > 0 ? piece : piece.Reversed();
    };
    const auto floor = faces(part, up);
    if (floor.empty()) return {};
    std::vector<std::vector<TopoDS_Face>> feet;
    TopTools_IndexedMapOfShape old, edges, below, both;
    for (const auto& f : floor) old.Add(f);
    for (const auto& t : tools) {
        feet.push_back(faces(t, up.Reversed()));
        if (feet.back().empty()) return {};
        for (const auto& f : feet.back()) old.Add(f); // it can be the very face of the part
    }
    TopTools_IndexedDataMapOfShapeListOfShape parts; // of each of them
    if (old.Extent() == 1) { TopTools_ListOfShape itself; itself.Append(old(1)); parts.Add(old(1), itself); }
    else {
        TopTools_ListOfShape flat;
        for (int k = 1; k <= old.Extent(); ++k) { flat.Append(old(k)); TopExp::MapShapes(old(k), TopAbs_EDGE, edges); }
        BRepAlgoAPI_BuilderAlgo cut;
        cut.SetArguments(flat);
        cut.Build();
        if (!cut.IsDone() || cut.HasErrors()) return {};
        BRepTools_ReShape back; // the faces beside them know only the old edges, so each edge has to stay as it was
        TopTools_IndexedMapOfShape used;
        for (int k = 1; k <= edges.Extent(); ++k) {
            const TopoDS_Edge from = TopoDS::Edge(edges(k).Oriented(TopAbs_FORWARD));
            if (cut.IsDeleted(from)) return {};
            const TopTools_ListOfShape& now = cut.Modified(from);
            if (now.IsEmpty()) continue;
            const TopoDS_Edge to = TopoDS::Edge(now.First().Oriented(TopAbs_FORWARD));
            const BRepAdaptor_Curve a(from), b(to);
            TopoDS_Vertex a1, a2, b1, b2;
            TopExp::Vertices(from, a1, a2);
            TopExp::Vertices(to, b1, b2);
            if (now.Extent() != 1 || used.Contains(to) || !a1.IsSame(b1) || !a2.IsSame(b2) || a.FirstParameter() != b.FirstParameter() || a.LastParameter() != b.LastParameter()) return {};
            for (double at : {0., 0.3, 0.7, 1.}) { const double u = a.FirstParameter() + (a.LastParameter() - a.FirstParameter()) * at; if (a.Value(u).Distance(b.Value(u)) > 1e-7) return {}; }
            used.Add(to);
            back.Replace(to, from);
        }
        TopTools_IndexedDataMapOfShapeListOfShape made; // one new face for each piece, also when it belongs to two
        for (int k = 1; k <= old.Extent(); ++k) {
            TopTools_ListOfShape p = cut.Modified(old(k)), list;
            if (p.IsEmpty()) p.Append(old(k));
            for (const auto& f : p) {
                if (!made.Contains(f)) { TopTools_ListOfShape one; one.Append(back.Apply(f.Oriented(TopAbs_FORWARD))); made.Add(f, one); }
                list.Append(made.FindFromKey(f).First());
            }
            parts.Add(old(k), list);
        }
    }
    const auto pieces = [&](const TopoDS_Face& f) -> const TopTools_ListOfShape& { return parts.FindFromKey(f); };
    for (const auto& f : floor) for (const auto& p : pieces(f)) below.Add(p);
    for (const auto& foot : feet) for (const auto& f : foot) for (const auto& p : pieces(f)) if (below.Contains(p)) both.Add(p);
    std::vector<TopoDS_Shape> skin;
    const auto keep = [&](const TopoDS_Shape& s, const std::vector<TopoDS_Face>& cutUp) {
        for (TopExp_Explorer x(s, TopAbs_FACE); x.More(); x.Next()) { // in the order that they had
            const auto f = std::find_if(cutUp.begin(), cutUp.end(), [&](const TopoDS_Face& c) { return c.IsSame(x.Current()); });
            if (f == cutUp.end()) {
                skin.push_back(x.Current());
                if (const std::string* n = known.find(x.Current())) names.set(x.Current(), *n);
                continue;
            }
            for (const auto& p : pieces(*f)) if (!both.Contains(p)) {
                skin.push_back(turned(p, *f));
                if (const std::string* n = known.find(*f)) names.set(p, *n);
            }
        }
    };
    TopoDS_Compound all;
    builder.MakeCompound(all);
    keep(part, floor);
    size_t i = 0;
    for (const auto& t : tools) {
        const auto& foot = feet[i++];
        bool stands = false;
        for (const auto& f : foot) for (const auto& p : pieces(f)) stands = stands || both.Contains(p);
        if (stands) keep(t, foot);
        else { // it only touches the part along a line
            builder.Add(all, t);
            for (TopExp_Explorer f(t, TopAbs_FACE); f.More(); f.Next()) if (const std::string* n = known.find(f.Current())) names.set(f.Current(), *n);
        }
    }
    // What hangs together is one shell; there can be closed rooms inside.
    TopTools_IndexedDataMapOfShapeListOfShape around;
    TopTools_IndexedMapOfShape own;
    for (const auto& f : skin) { own.Add(f); TopExp::MapShapesAndAncestors(f, TopAbs_EDGE, TopAbs_FACE, around); }
    if (own.Extent() != int(skin.size())) return {};
    TopoDS_Solid solid;
    builder.MakeSolid(solid);
    std::vector<int> group(skin.size(), -1);
    std::vector<TopoDS_Shell> shells;
    for (size_t start = 0; start < skin.size(); ++start) {
        if (group[start] >= 0) continue;
        std::vector<size_t> next{start};
        group[start] = int(shells.size());
        while (!next.empty()) {
            const TopoDS_Shape f = skin[next.back()];
            next.pop_back();
            for (TopExp_Explorer e(f, TopAbs_EDGE); e.More(); e.Next()) if (const auto& sides = around.FindFromKey(e.Current()); sides.Extent() < 3) // a room that only touches another along an edge is one of its own
                for (const auto& o : sides) if (const size_t k = size_t(own.FindIndex(o)) - 1; group[k] < 0) { group[k] = int(shells.size()); next.push_back(k); }
        }
        shells.emplace_back();
        builder.MakeShell(shells.back());
    }
    for (size_t k = 0; k < skin.size(); ++k) builder.Add(shells[size_t(group[k])], skin[k]);
    for (auto& shell : shells) { shell.Closed(Standard_True); builder.Add(solid, shell); }
    builder.Add(all, solid);
    return all;
}

// A part that is not all under the plane: what stands on the flat faces there is taken off it and closed below, so that it can
// be joined with the new solids first. The part itself, with its threads, then has nothing over the plane. False when it is not as simple.
bool lifted(const TopoDS_Shape& whole, const gp_Pln& seat, TopoDS_Shape& rest, TopTools_ListOfShape& posts) {
    const gp_Dir up = seat.Axis().Direction();
    const gp_Pln over(seat.Location(), up.Reversed());
    TopExp_Explorer one(whole, TopAbs_SHELL);
    if (!one.More()) return false;
    one.Next();
    if (one.More()) return false; // with a closed room inside
    std::vector<TopoDS_Face> faces, floor;
    for (TopExp_Explorer x(whole, TopAbs_FACE); x.More(); x.Next()) {
        const TopoDS_Face f = TopoDS::Face(x.Current());
        const BRepAdaptor_Surface a(f, Standard_False);
        bool flat = a.GetType() == GeomAbs_Plane && a.Plane().Axis().Direction().IsParallel(up, 1e-9) && seat.Distance(a.Plane().Location()) < 1e-6;
        if (flat) {
            const gp_Dir n = (a.Plane().Position().Direct() != (f.Orientation() == TopAbs_REVERSED)) ? a.Plane().Axis().Direction() : a.Plane().Axis().Direction().Reversed();
            flat = n.Dot(up) > 0;
        }
        (flat ? floor : faces).push_back(f);
    }
    if (floor.empty()) return false;
    TopTools_IndexedDataMapOfShapeListOfShape around;
    for (const auto& f : faces) TopExp::MapShapesAndAncestors(f, TopAbs_EDGE, TopAbs_FACE, around);
    TopTools_IndexedMapOfShape own;
    for (const auto& f : faces) own.Add(f);
    if (own.Extent() != int(faces.size())) return false;
    std::vector<int> group(faces.size(), -1);
    std::vector<std::vector<size_t>> groups; // what hangs together without the floor
    for (size_t start = 0; start < faces.size(); ++start) {
        if (group[start] >= 0) continue;
        group[start] = int(groups.size());
        std::vector<size_t> all{start};
        for (size_t i = 0; i < all.size(); ++i) for (TopExp_Explorer e(faces[all[i]], TopAbs_EDGE); e.More(); e.Next())
            for (const auto& o : around.FindFromKey(e.Current())) if (const size_t k = size_t(own.FindIndex(o)) - 1; group[k] < 0) { group[k] = group[start]; all.push_back(k); }
        groups.push_back(std::move(all));
    }
    BRep_Builder builder;
    std::vector<TopoDS_Shell> shells(groups.size());
    std::vector<bool> high(groups.size());
    TopoDS_Shell below;
    builder.MakeShell(below);
    for (size_t g = 0; g < groups.size(); ++g) {
        TopoDS_Compound all;
        builder.MakeCompound(all);
        for (const size_t k : groups[g]) builder.Add(all, faces[k]);
        high[g] = under(all, over);
        if (!high[g] && !under(all, seat)) return false;
        if (high[g]) builder.MakeShell(shells[g]);
        for (const size_t k : groups[g]) builder.Add(high[g] ? shells[g] : below, faces[k]);
    }
    if (std::none_of(high.begin(), high.end(), [](bool h) { return h; })) return false;
    TopTools_IndexedMapOfShape feet; // every edge on which something stands has to be closed
    for (const auto& f : floor) {
        builder.Add(below, f);
        const TopoDS_Wire outline = BRepTools::OuterWire(f);
        for (TopoDS_Iterator w(f); w.More(); w.Next()) {
            if (w.Value().ShapeType() != TopAbs_WIRE) continue;
            int stands = -1, edges = 0, here = 0;
            for (TopExp_Explorer e(w.Value(), TopAbs_EDGE); e.More(); e.Next(), ++edges) if (around.Contains(e.Current()))
                if (const auto& next = around.FindFromKey(e.Current()); next.Extent() == 1) if (const int g = group[size_t(own.FindIndex(next.First())) - 1]; high[size_t(g)]) { ++here; stands = stands < 0 || stands == g ? g : -2; feet.Add(e.Current()); }
            if (!here) continue;
            if (stands < 0 || here != edges || w.Value().IsSame(outline)) return false;
            BRepBuilderAPI_MakeFace cap(seat, TopoDS::Wire(w.Value().Oriented(TopAbs_FORWARD)), Standard_True);
            if (!cap.IsDone()) return false;
            TopoDS_Face lid = cap.Face();
            const BRepAdaptor_Surface a(lid, Standard_False);
            const gp_Dir n = (a.Plane().Position().Direct() != (lid.Orientation() == TopAbs_REVERSED)) ? a.Plane().Axis().Direction() : a.Plane().Axis().Direction().Reversed();
            if (n.Dot(up) < 0) lid.Reverse();
            builder.Add(below, lid);
            builder.Add(shells[size_t(stands)], lid.Reversed());
        }
    }
    for (size_t g = 0; g < groups.size(); ++g) if (high[g]) for (const size_t k : groups[g]) for (TopExp_Explorer e(faces[k], TopAbs_EDGE); e.More(); e.Next())
        if (around.FindFromKey(e.Current()).Extent() == 1 && !BRep_Tool::Degenerated(TopoDS::Edge(e.Current())) && !BRep_Tool::IsClosed(TopoDS::Edge(e.Current()), faces[k]) && !feet.Contains(e.Current())) return false;
    const auto solid = [&](TopoDS_Shell& s) { s.Closed(Standard_True); TopoDS_Solid made; builder.MakeSolid(made); builder.Add(made, s); return made; };
    rest = solid(below);
    for (size_t g = 0; g < groups.size(); ++g) if (high[g]) posts.Append(solid(shells[g]));
    return true;
}

// `seat` is a plane that all the new solids stand on, at the side of its normal. `clear`: nothing of the part is near them there.
Outcome combine(const Body& in, std::vector<Solid> made, Combine how, const std::string& step, const TopoDS_Shape& loose = {}, const std::vector<TopoDS_Face>& flats = {}, const gp_Pln* seat = nullptr, const Twins& twins = {}, bool clear = false) {
    FaceNames names;
    TopTools_ListOfShape tools;
    Body tool; // all of them, for their names
    double sum = 0, most = 0;
    for (auto& m : made) {
        m.shape = onlySolids(m.shape);
        if (m.shape.IsNull()) return failed("The profile makes no solid.");
        double v = volumeOf(m.shape);
        if (v < 0) { m.shape.Reverse(); v = -v; }
        if (!(v > 1e-9) || !wellFormed(m.shape)) return failed("The result would touch or cross itself.");
        sum += v;
        most = std::max(most, v);
        tools.Append(m.shape);
    }
    if (in.empty() && (how == Combine::Cut || how == Combine::Intersect)) return failed("There is no body yet. Use Join or New Body.");
    // Several tools become one, which also drops the walls between them.
    if (tools.Extent() > 1 && apart(made, flats)) {
        FaceNames all;
        TopoDS_Compound each;
        BRep_Builder builder;
        builder.MakeCompound(each);
        for (const auto& m : made) {
            all.add(nameBody(m.shape, m.names, {}, step));
            for (TopExp_Explorer s(m.shape, TopAbs_SOLID); s.More(); s.Next()) builder.Add(each, s.Current());
        }
        tool = nameBody(onlySolids(merged(each, {}, all)), all, {}, step);
    } else if (tools.Extent() > 1) {
        TopTools_ListOfShape first, rest;
        for (const auto& t : tools) (first.IsEmpty() ? first : rest).Append(t);
        if (!surely(large(tools), [&](bool cores) {
            BRepAlgoAPI_Fuse fuse;
            fuse.SetArguments(first);
            fuse.SetTools(rest);
            fuse.SetRunParallel(cores);
            trust(fuse, first, rest);
            fuse.Build();
            double joined = 0;
            if (!fuse.IsDone() || !sound(fuse.Shape(), &joined)) return false;
            FaceNames all;
            for (const auto& m : made) follow(fuse, nameBody(m.shape, m.names, {}, step), all);
            const TopoDS_Shape one = onlySolids(merged(fuse.Shape(), {}, all, {}, joined));
            if (double v = 0; !sound(one, &v) || v > sum * (1 + 1e-6) || v < most * (1 - 1e-6)) return false;
            tool = nameBody(one, all, {}, step);
            return true;
        })) return failed("The profiles cannot be joined.");
    } else tool = nameBody(made[0].shape, made[0].names, {}, step);
    if (in.empty()) return {tool, {}};

    if (how == Combine::NewBody) {
        names.add(in);
        names.add(tool);
        TopoDS_Compound all;
        BRep_Builder builder;
        builder.MakeCompound(all);
        for (const Body* b : std::initializer_list<const Body*>{&in, &tool}) for (TopExp_Explorer s(b->shape, TopAbs_SOLID); s.More(); s.Next()) builder.Add(all, s.Current());
        return {nameBody(all, names, in, step), {}};
    }
    // Every body stays one of its own: only those that the tool touches take part.
    TopTools_ListOfShape cutters;
    for (TopExp_Explorer s(tool.shape, TopAbs_SOLID); s.More(); s.Next()) cutters.Append(s.Current());
    TopTools_IndexedMapOfShape bodies;
    TopExp::MapShapes(in.shape, TopAbs_SOLID, bodies);
    std::vector<TopoDS_Shape> parts;
    std::vector<bool> touched;
    Bnd_Box around;
    BRepBndLib::Add(tool.shape, around, Standard_False);
    around.Enlarge(1e-5);
    for (int i = 1; i <= bodies.Extent(); ++i) {
        parts.push_back(bodies(i));
        if (bodies.Extent() == 1) { touched.push_back(true); break; }
        Bnd_Box box; // most bodies are far away, which is quickly seen
        BRepBndLib::Add(bodies(i), box, Standard_False);
        if (box.IsOut(around)) { touched.push_back(false); continue; }
        const BRepExtrema_DistShapeShape gap(bodies(i), tool.shape);
        touched.push_back(gap.IsDone() && gap.Value() < 1e-6);
    }
    const double before = volumeOf(in.shape);
    const auto once = [&](const TopTools_ListOfShape& on, TopoDS_Shape& result, bool cores) {
        BRepAlgoAPI_Fuse fuse;
        BRepAlgoAPI_Cut cut;
        BRepAlgoAPI_Common common;
        BRepAlgoAPI_BooleanOperation& op = how == Combine::Join ? static_cast<BRepAlgoAPI_BooleanOperation&>(fuse) : how == Combine::Cut ? static_cast<BRepAlgoAPI_BooleanOperation&>(cut) : common;
        op.SetArguments(on);
        op.SetTools(cutters);
        op.SetRunParallel(cores);
        trust(op, on, cutters);
        op.Build();
        if (!op.IsDone() || op.HasErrors()) return false;
        result = onlySolids(op.Shape());
        if (result.IsNull()) return !cores; // is there truly nothing left?
        double volume = 0;
        if (!sound(result, &volume)) return false;
        if (cores) { // a whole shape can still lack a piece
            double had = 0, came = 0, biggest = 0;
            for (const auto& o : on) { const double v = volumeOf(o); had += v; biggest = std::max(biggest, v); }
            for (const auto& c : cutters) { const double v = volumeOf(c); came += v; biggest = std::max(biggest, v); }
            const double low = how == Combine::Join ? std::max(had, biggest) : how == Combine::Cut ? had - came : 0, high = how == Combine::Join ? had + came : how == Combine::Cut ? had : std::min(had, came), slack = 1e-4 * (had + came);
            if (volume < low - slack || volume > high + slack) return false;
        }
        follow(op, in, names);
        follow(op, tool, names);
        result = onlySolids(merged(result, in, names, loose, volume));
        return true;
    };
    const auto run = [&](const TopTools_ListOfShape& on, TopoDS_Shape& result) -> std::string {
        return surely(large(on) || large(cutters), [&](bool cores) { return once(on, result, cores); }) ? "" : "The shapes cannot be combined.";
    };
    if (how == Combine::Join) {
        TopTools_ListOfShape on;
        size_t first = parts.size();
        for (size_t i = 0; i < parts.size(); ++i) if (touched[i]) { on.Append(parts[i]); first = std::min(first, i); }
        if (on.IsEmpty()) { names.add(tool); parts.push_back(tool.shape); }
        else {
            TopoDS_Shape result;
            bool done = false;
            if (seat && on.Extent() == 1) try {
                FaceNames now, was, newer;
                TopoDS_Compound touched;
                was.add(in);
                double volume = 0, sum = volumeOf(on.First());
                for (const auto& t : cutters) sum += volumeOf(t);
                TopoDS_Shape quick, rest;
                TopTools_ListOfShape posts;
                if (clear || under(on.First(), *seat)) {
                    newer.add(tool);
                    quick = stacked(on.First(), cutters, *seat, twins, was, newer, now, touched);
                } else if (lifted(on.First(), *seat, rest, posts)) {
                    BRepAlgoAPI_Fuse join;
                    join.SetArguments(cutters);
                    join.SetTools(posts);
                    join.SetRunParallel(large(cutters) || large(posts));
                    trust(join, cutters, posts);
                    join.Build();
                    double high = 0, both = 0, most = 0;
                    for (const auto* l : {&cutters, &posts}) for (const auto& s : *l) { const double v = volumeOf(s); both += v; most = std::max(most, v); }
                    if (join.IsDone() && !join.HasErrors() && sound(join.Shape(), &high) && high > most * (1 - 1e-6) && high < both * (1 + 1e-4)) {
                        sum = volumeOf(rest) + high; // they may have a little in common, as at the turns of a thread
                        follow(join, tool, newer);
                        follow(join, in, newer);
                        Twins same;
                        for (const auto& [a, b] : twins) {
                            const TopTools_ListOfShape& to = join.Modified(b);
                            if (to.Extent() < 2) same.push_back({a, to.IsEmpty() ? b : TopoDS::Edge(to.First())});
                        }
                        TopTools_ListOfShape all;
                        for (TopExp_Explorer s(join.Shape(), TopAbs_SOLID); s.More(); s.Next()) all.Append(s.Current());
                        quick = stacked(rest, all, *seat, same, was, newer, now, touched);
                    }
                }
                if (!quick.IsNull() && sound(quick, &volume) && std::abs(volume - sum) < 1e-4 * sum) { // nothing may be lost or be there twice; the kernel measures faces between splines only about so well
                    now.add(in);
                    names = now;
                    result = onlySolids(merged(quick, in, names, touched, volume));
                    done = !result.IsNull();
                }
            } catch (const Standard_Failure&) {}
            if (!done) names = FaceNames();
            if (const auto e = done ? std::string() : run(on, result); !e.empty() || result.IsNull()) return failed(e.empty() ? "The shapes cannot be combined." : e);
            for (size_t i = 0; i < parts.size(); ++i) if (touched[i]) parts[i] = i == first ? result : TopoDS_Shape();
        }
    } else for (size_t i = 0; i < parts.size(); ++i) if (touched[i]) {
        TopTools_ListOfShape on;
        on.Append(parts[i]);
        TopoDS_Shape result;
        if (const auto e = run(on, result); !e.empty()) return failed(e);
        parts[i] = result;
    }
    names.add(in);
    TopoDS_Compound all;
    BRep_Builder builder;
    builder.MakeCompound(all);
    int solids = 0;
    for (const auto& p : parts) if (!p.IsNull()) for (TopExp_Explorer s(p, TopAbs_SOLID); s.More(); s.Next()) { builder.Add(all, s.Current()); ++solids; }
    if (!solids) return failed(how == Combine::Cut ? "Nothing would be left of the body." : "The shapes do not touch.");
    const TopoDS_Shape result = onlySolids(all);
    const double after = volumeOf(result);
    if (how == Combine::Cut && std::abs(before - after) < 1e-7 * before) return failed("The cut does not reach the body.");
    if (how == Combine::Intersect && std::none_of(touched.begin(), touched.end(), [](bool t) { return t; })) return failed("The shapes do not touch.");
    if (how == Combine::Join && after < before * (1 - 1e-7)) return failed("The shapes cannot be combined.");
    return {nameBody(result, names, in, step), {}};
}

// Moves a profile before it is used; the names of its edges move along.
template <class Trsf> ProfileFace moved(const ProfileFace& p, const Trsf& t) {
    BRepBuilderAPI_Transform move(p.face, t, Standard_True);
    ProfileFace r{TopoDS::Face(move.Shape()), p.up, {}};
    for (const auto& [e, n] : p.edges) r.edges.push_back({move.ModifiedShape(e), n});
    return r;
}
// The side faces that each edge of the profile made
template <class Op> void nameSides(Op& op, const ProfileFace& p, const std::string& step, FaceNames& names) {
    for (const auto& [e, n] : p.edges) for (const auto& f : op.Generated(e)) if (f.ShapeType() == TopAbs_FACE) names.set(f, step + ":" + n);
}
void nameAll(const TopoDS_Shape& shape, const std::string& name, FaceNames& names) {
    for (TopExp_Explorer f(shape, TopAbs_FACE); f.More(); f.Next()) names.set(f.Current(), name);
}

double pathGap(const TopoDS_Wire& path, const gp_Pnt& p, bool end) {
    TopoDS_Vertex a, b;
    TopExp::Vertices(path, a, b);
    return a.IsNull() ? 1e300 : BRep_Tool::Pnt(end ? b : a).Distance(p);
}
} // namespace

gp_Pnt place(const gp_Ax3& plane, Dot p) { return plane.Location().Translated(gp_Vec(plane.XDirection()) * p.x + gp_Vec(plane.YDirection()) * p.y); }
Dot flat(const gp_Ax3& plane, const gp_Pnt& p) {
    const gp_Vec v(plane.Location(), p);
    return {v.Dot(plane.XDirection()), v.Dot(plane.YDirection())};
}

// An ellipse or a spline for the kernel, between two values of `t`. `from` and `to` become its parameters.
static Handle(Geom_Curve) bentCurve(const Bent& b, const gp_Ax3& plane, double& from, double& to) {
    if (b.round()) { // its first axis has to be the longer one
        const bool turned = size(b.v()) > size(b.u());
        const Dot x = turned ? b.v() : b.u();
        const gp_Vec along(place(plane, {0, 0}), place(plane, x));
        const double more = b.start() - (turned ? 90 : 0);
        from = (from + more) * kPi / 180;
        to = (to + more) * kPi / 180;
        return new Geom_Ellipse(gp_Ax2(place(plane, b.centre()), plane.Direction(), gp_Dir(along)), size(x), size(turned ? b.u() : b.v()));
    }
    std::vector<Dot> p;
    std::vector<double> k;
    b.poles(from, to, p, k);
    TColgp_Array1OfPnt poles(1, int(p.size()));
    for (size_t i = 0; i < p.size(); ++i) poles(int(i) + 1) = place(plane, p[i]);
    TColStd_Array1OfReal knots(1, int(k.size()));
    TColStd_Array1OfInteger times(1, int(k.size()));
    for (size_t i = 0; i < k.size(); ++i) { knots(int(i) + 1) = k[i]; times(int(i) + 1) = i && i + 1 < k.size() ? 1 : 4; }
    from = k.front();
    to = k.back();
    return new Geom_BSplineCurve(poles, knots, times, 3);
}

TopoDS_Edge curveEdge(const Sketch& s, const SketchCurve& c, const gp_Ax3& plane) {
    if (c.kind == CurveKind::Line) return BRepBuilderAPI_MakeEdge(place(plane, s.at(c.a)), place(plane, s.at(c.b)));
    if (isBent(c)) {
        double from = 0, to = sweep(s, c);
        const Handle(Geom_Curve) curve = bentCurve(*bentOf(s, c), plane, from, to);
        return BRepBuilderAPI_MakeEdge(curve, from, to);
    }
    const gp_Circ circle(gp_Ax2(place(plane, s.at(c.c)), plane.Direction(), plane.XDirection()), c.r);
    if (c.kind == CurveKind::Circle) return BRepBuilderAPI_MakeEdge(circle);
    const Dot d = s.at(c.a) - s.at(c.c);
    const double from = std::atan2(d.y, d.x);
    return BRepBuilderAPI_MakeEdge(circle, from, from + sweep(s, c) * kPi / 180);
}

ProfileFace profileFace(const Sketch& s, const Region& r, const gp_Ax3& plane) {
    ProfileFace out;
    out.up = plane.Direction();
    const auto wireOf = [&](const Loop& loop) {
        std::vector<TopoDS_Vertex> corners;
        BRep_Builder builder;
        for (const auto& p : loop) {
            TopoDS_Vertex v;
            builder.MakeVertex(v, place(plane, p.a), 2e-6); // ends may be up to 1e-6 apart
            corners.push_back(v);
        }
        BRepBuilderAPI_MakeWire wire;
        for (size_t i = 0; i < loop.size(); ++i) {
            const Piece& p = loop[i];
            const auto& c = *s.curve(p.curve);
            const TopoDS_Vertex a = corners[i], b = corners[(i + 1) % loop.size()];
            TopoDS_Edge e;
            if (c.kind == CurveKind::Line) e = BRepBuilderAPI_MakeEdge(a, b);
            else if (isBent(c)) {
                const bool forward = p.to > p.from;
                double u = std::min(p.from, p.to), v = std::max(p.from, p.to);
                const Handle(Geom_Curve) curve = bentCurve(*bentOf(s, c), plane, u, v);
                e = BRepBuilderAPI_MakeEdge(curve, forward ? a : b, forward ? b : a, u, v);
                if (!forward) e.Reverse();
            }
            else {
                const double start = c.kind == CurveKind::Arc ? std::atan2(s.at(c.a).y - s.at(c.c).y, s.at(c.a).x - s.at(c.c).x) : 0;
                const bool forward = p.to > p.from;
                const gp_Ax2 ax(place(plane, s.at(c.c)), plane.Direction(), plane.XDirection());
                const double u = start + std::min(p.from, p.to) * kPi / 180, v = start + std::max(p.from, p.to) * kPi / 180;
                const Handle(Geom_Circle) circle = new Geom_Circle(ax, c.r);
                e = BRepBuilderAPI_MakeEdge(circle, forward ? a : b, forward ? b : a, u, v);
                if (!forward) e.Reverse();
            }
            wire.Add(e);
            out.edges.push_back({wire.Edge(), "c" + std::to_string(p.curve)});
        }
        return wire.Wire();
    };
    BRepBuilderAPI_MakeFace face(gp_Pln(plane), wireOf(r.outer), Standard_True);
    for (const auto& h : r.holes) face.Add(wireOf(h));
    out.face = face.Face();
    return out;
}

bool profileFace(const Body& body, const TopoDS_Face& face, ProfileFace& out) {
    const BRepAdaptor_Surface surface(face);
    if (surface.GetType() != GeomAbs_Plane) return false;
    out.face = face;
    out.up = surface.Plane().Axis().Direction();
    if (!surface.Plane().Direct()) out.up.Reverse();
    if (face.Orientation() == TopAbs_REVERSED) out.up.Reverse();
    out.edges.clear();
    for (TopExp_Explorer e(face, TopAbs_EDGE); e.More(); e.Next()) out.edges.push_back({e.Current(), shortened("e" + edgeName(body, TopoDS::Edge(e.Current())))});
    return true;
}

// How far the part goes on over the profiles, when what would be extruded in there is nothing but its own material. Only what comes out of it
// then has to be added. 0 when that is not certain: all along the way nothing of the part may be near but flat faces across it, at the profiles
// and where it comes out.
static double within(const Body& in, const std::vector<ProfileFace>& profiles, const gp_Dir& way, double length) {
    TopTools_IndexedMapOfShape solids, faces;
    TopExp::MapShapes(in.shape, TopAbs_SOLID, solids);
    if (solids.Extent() != 1) return 0;
    TopExp::MapShapes(solids(1), TopAbs_FACE, faces);
    const gp_Pnt base = middle(profiles[0].face);
    struct Other { Bnd_Box box; double at = -1; }; // `at`: how far a flat face across the way is from the profiles
    struct End { std::unique_ptr<BRepTopAdaptor_FClass2d> face; gp_Pln plane; double at; };
    std::vector<Other> others;
    std::vector<End> ends; // that look along the way
    for (int i = 1; i <= faces.Extent(); ++i) {
        const TopoDS_Face face = TopoDS::Face(faces(i));
        const BRepAdaptor_Surface a(face, Standard_False);
        Other o;
        BRepBndLib::Add(face, o.box, Standard_False);
        if (a.GetType() == GeomAbs_Plane && a.Plane().Axis().Direction().IsParallel(way, 1e-9)) {
            o.at = gp_Vec(base, a.Plane().Location()).Dot(gp_Vec(way));
            const gp_Dir n = a.Plane().Position().Direct() != (face.Orientation() == TopAbs_REVERSED) ? a.Plane().Axis().Direction() : a.Plane().Axis().Direction().Reversed();
            if (o.at > 1e-3 && o.at < length - 1e-3 && n.Dot(way) > 0) ends.push_back({std::make_unique<BRepTopAdaptor_FClass2d>(face, 1e-7), a.Plane(), o.at});
        }
        others.push_back(std::move(o));
    }
    double top = 0;
    for (const auto& p : profiles) {
        const gp_Pnt on = middle(TopoDS::Edge(TopExp_Explorer(p.face, TopAbs_EDGE).Current()));
        double here = 0;
        for (const auto& e : ends) {
            double u = 0, v = 0;
            ElSLib::Parameters(e.plane, on.Translated(gp_Vec(way) * e.at), u, v);
            if (e.face->Perform({u, v}) != TopAbs_IN) continue;
            if (here > 0) return 0;
            here = e.at;
        }
        if (here <= 0 || (top > 0 && std::abs(here - top) > 1e-6)) return 0;
        if (top <= 0) top = here;
        Bnd_Box box;
        BRepBndLib::Add(p.face, box, Standard_False);
        gp_Trsf there;
        there.SetTranslation(gp_Vec(way) * length);
        box.Add(box.Transformed(there));
        box.Enlarge(1e-4);
        for (const auto& o : others) if (std::abs(o.at) > 1e-6 && std::abs(o.at - top) > 1e-6 && !o.box.IsOut(box)) return 0;
    }
    return top;
}

Outcome extrude(const Body& in, const std::vector<ProfileFace>& profiles, double from, double to, Combine how, const std::string& step, double taper) {
    if (profiles.empty()) return failed("Select a profile first.");
    if (std::abs(to - from) < 1e-4) return failed("The distance is zero.");
    if (std::abs(taper) > 80) return failed("The taper angle can be from -80 to 80 degrees.");
    const bool tapers = std::abs(taper) > 1e-6;
    const char* sorry = tapers ? "This taper angle is not possible here. Try a smaller one or a shorter distance." : "This profile cannot be extruded.";
    return guarded(sorry, [&]() -> Outcome {
        std::vector<Solid> made;
        Twins twins;
        std::vector<TopoDS_Face> flats; // when they lie in one plane
        if (!tapers) for (const auto& p : profiles) if (p.up.IsEqual(profiles[0].up, 1e-9) && std::abs(gp_Vec(middle(profiles[0].face), middle(p.face)).Dot(p.up)) < 1e-6) flats.push_back(p.face);
        if (flats.size() != profiles.size()) flats.clear();
        const bool on = !flats.empty() && std::min(std::abs(from), std::abs(to)) < 1e-9; // they start in the plane of the profiles
        const gp_Dir way = from + to > 0 ? profiles[0].up : profiles[0].up.Reversed();
        const double skip = on && how == Combine::Join && !in.empty() ? within(in, profiles, way, std::abs(to - from)) : 0;
        const auto add = [&](const ProfileFace& p, double from, double to) {
            gp_Trsf t;
            t.SetTranslation(gp_Vec(p.up) * from);
            const ProfileFace start = moved(p, t);
            if (std::abs(from) < 1e-12) for (TopExp_Explorer a(p.face, TopAbs_EDGE), b(start.face, TopAbs_EDGE); a.More() && b.More(); a.Next(), b.Next()) twins.push_back({TopoDS::Edge(a.Current()), TopoDS::Edge(b.Current())});
            Solid own; // with tapered walls made here
            if (tapers) {
                const Tapered t = taperedPrism(start, to > from ? p.up : p.up.Reversed(), std::abs(to - from), std::tan(taper * kPi / 180) * std::abs(to - from));
                if (t.known && (t.shape.IsNull() || !sound(t.shape))) return false;
                own.shape = t.shape;
                for (const auto& [f, n] : t.names) own.names.set(f, step + ":" + n);
                if (t.known && (t.exact || t.hard)) { made.push_back(std::move(own)); return true; }
            }
            BRepPrimAPI_MakePrism prism(start.face, gp_Vec(p.up) * (to - from));
            Solid s{prism.Shape(), {}};
            nameAll(prism.FirstShape(), step + ":start", s.names);
            nameAll(prism.LastShape(), step + ":end", s.names);
            nameSides(prism, start, step, s.names);
            if (tapers) { // the profile keeps its size, the far end grows with a positive angle
                const auto drafted = [&] {
                    const gp_Dir way = to > from ? p.up : p.up.Reversed();
                    BRepOffsetAPI_DraftAngle draft(s.shape);
                    const gp_Pln neutral(middle(start.face), way);
                    for (const auto& [e, n] : start.edges) for (const auto& f : prism.Generated(e)) if (f.ShapeType() == TopAbs_FACE) {
                        draft.Add(TopoDS::Face(f), way, -taper * kPi / 180, neutral);
                        if (!draft.AddDone()) return false;
                    }
                    draft.Build();
                    if (!draft.IsDone() || !sound(onlySolids(draft.Shape())) || BRepExtrema_DistShapeShape(draft.Shape(), start.face).Value() > 1e-6) return false;
                    FaceNames names;
                    follow(draft, nameBody(s.shape, s.names, {}, step), names);
                    s = {draft.Shape(), names};
                    return true;
                };
                bool done = false;
                try { done = drafted(); } catch (const Standard_Failure&) {}
                if (!done && own.shape.IsNull()) return false;
                if (!done) s = std::move(own);
            }
            made.push_back(std::move(s));
            return true;
        };
        for (const auto& p : profiles) {
            const bool both = tapers && from < -1e-9 && to > 1e-9; // each side tapers away from the profile
            if (both ? !add(p, 0, to) || !add(p, 0, from) : !(std::abs(to) < std::abs(from) ? add(p, to + (from > to ? skip : -skip), from) : add(p, from + (to > from ? skip : -skip), to))) return failed(sorry);
        }
        const gp_Pln seat(middle(profiles[0].face).Translated(gp_Vec(way) * skip), way);
        return combine(in, std::move(made), how, step, {}, flats, on ? &seat : nullptr, twins, skip > 0);
    });
}

int sideOf(const ProfileFace& p, const TopoDS_Face& target) {
    const BRepAdaptor_Surface s(target);
    const gp_Pnt from = middle(p.face);
    if (s.GetType() != GeomAbs_Plane) return gp_Vec(from, middle(target)).Dot(p.up) < 0 ? -1 : 1;
    const gp_Vec n(s.Plane().Axis().Direction());
    const double lean = n.Dot(p.up), away = gp_Vec(from, s.Plane().Location()).Dot(n);
    return away * lean < 0 ? -1 : 1;
}

Outcome extrudeUntil(const Body& in, const std::vector<ProfileFace>& profiles, const TopoDS_Face& target, Combine how, const std::string& step) {
    const char *const open = "The surface does not reach over the whole profile.", *const through = "The surface goes through the profile.";
    if (profiles.empty()) return failed("Select a profile first.");
    return guarded("This profile cannot be extruded up to that surface.", [&]() -> Outcome {
        const BRepAdaptor_Surface s(target);
        const auto kind = s.GetType();
        if (kind == GeomAbs_Plane) { // parallel to all of the profiles: as if this distance was entered
            const gp_Vec n(s.Plane().Axis().Direction());
            std::vector<double> away;
            for (const auto& p : profiles) if (const double lean = n.Dot(gp_Vec(p.up)); std::abs(lean) > 1 - 1e-12) away.push_back(gp_Vec(middle(p.face), s.Plane().Location()).Dot(n) / lean);
            if (away.size() == profiles.size() && std::abs(away[0]) > 1e-4 && std::all_of(away.begin(), away.end(), [&](double d) { return std::abs(d - away[0]) < 1e-9; })) return extrude(in, profiles, 0, away[0], how, step, 0);
        }
        std::vector<Solid> made;
        const auto prismOf = [&](const ProfileFace& p, double d, const char* end) {
            BRepPrimAPI_MakePrism prism(p.face, gp_Vec(p.up) * d);
            Solid solid{prism.Shape(), {}};
            nameAll(prism.FirstShape(), step + ":start", solid.names);
            nameAll(prism.LastShape(), step + end, solid.names);
            nameSides(prism, p, step, solid.names);
            return solid;
        };
        for (const auto& p : profiles) {
            const gp_Vec up(p.up);
            Bnd_Box box;
            BRepBndLib::Add(p.face, box, Standard_False);
            const double wide = std::sqrt(box.SquareExtent());
            const int first = sideOf(p, target);
            double far = 0;
            TopoDS_Face tool;
            if (kind == GeomAbs_Plane) {
                const gp_Vec n(s.Plane().Axis().Direction());
                const double lean = n.Dot(up);
                if (std::abs(lean) < 1e-6) return failed(open);
                const auto away = [&](const gp_Pnt& q) { return gp_Vec(q, s.Plane().Location()).Dot(n) / lean; };
                const gp_Pnt from = middle(p.face);
                if (std::abs(lean) > 1 - 1e-12) { // parallel: as if this distance was entered
                    if (std::abs(away(from)) < 1e-6) return failed("The surface lies in the plane of the profile.");
                    made.push_back(prismOf(p, away(from), ":end"));
                    continue;
                }
                double low = 1e300, high = -1e300;
                for (TopExp_Explorer e(p.face, TopAbs_EDGE); e.More(); e.Next()) {
                    const BRepAdaptor_Curve c(TopoDS::Edge(e.Current()));
                    for (int i = 0; i <= 24; ++i) { const double d = away(c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * i / 24)); low = std::min(low, d); high = std::max(high, d); }
                }
                if (low < 1e-6 && high > -1e-6) return failed(through);
                far = std::max(-low, high) * 1.1 + 1;
                if (far > 1e6) return failed(open);
                const double r = wide / std::abs(lean) * 1.5 + 1;
                tool = BRepBuilderAPI_MakeFace(gp_Pln(from.Translated(up * away(from)), gp_Dir(n)), -r, r, -r, r).Face();
            } else {
                BRepBndLib::Add(target, box, Standard_False);
                far = std::sqrt(box.SquareExtent()) * 1.5 + 10;
                const auto along = [&](const gp_Ax1& axis) { return gp_Vec(axis.Location(), middle(p.face)).Dot(axis.Direction()); };
                if (kind == GeomAbs_Cylinder) { const double m = along(s.Cylinder().Axis()); tool = BRepBuilderAPI_MakeFace(s.Cylinder(), 0, 2 * kPi, m - 2 * far, m + 2 * far).Face(); }
                else if (kind == GeomAbs_Cone) { // not over its tip
                    const gp_Cone cone = s.Cone();
                    const double tip = -cone.RefRadius() / std::sin(cone.SemiAngle()), a = s.FirstVParameter(), b = s.LastVParameter();
                    tool = (a + b) / 2 > tip ? BRepBuilderAPI_MakeFace(cone, 0, 2 * kPi, std::max(tip, a - 2 * far), b + 2 * far).Face() : BRepBuilderAPI_MakeFace(cone, 0, 2 * kPi, a - 2 * far, std::min(tip, b + 2 * far)).Face();
                }
                else if (kind == GeomAbs_Sphere) tool = BRepBuilderAPI_MakeFace(s.Sphere(), 0, 2 * kPi, -kPi / 2, kPi / 2).Face();
                else if (kind == GeomAbs_Torus) tool = BRepBuilderAPI_MakeFace(s.Torus(), 0, 2 * kPi, 0, 2 * kPi).Face();
                else tool = target;
            }
            std::string why;
            for (const int way : {first, -first}) {
                if (way != first && kind == GeomAbs_Plane) break;
                const Solid prism = prismOf(p, way * far, ":far");
                const Body whole = nameBody(prism.shape, prism.names, {}, step);
                BRepAlgoAPI_Splitter op;
                TopTools_ListOfShape on, with;
                on.Append(whole.shape);
                with.Append(tool);
                op.SetArguments(on);
                op.SetTools(with);
                op.SetRunParallel(Standard_False);
                op.Build();
                std::string wrong = open;
                Solid piece;
                int pieces = 0;
                if (op.IsDone() && !op.HasErrors()) {
                    follow(op, whole, piece.names);
                    for (const auto& f : op.Modified(tool)) piece.names.set(f, step + ":end");
                    for (TopExp_Explorer x(op.Shape(), TopAbs_SOLID); x.More(); x.Next()) {
                        int starts = 0, ends = 0, fars = 0;
                        for (TopExp_Explorer f(x.Current(), TopAbs_FACE); f.More(); f.Next()) if (const auto* n = piece.names.find(f.Current())) { starts += *n == step + ":start"; ends += *n == step + ":end"; fars += *n == step + ":far"; }
                        if (!starts) continue;
                        if (++pieces > 1 || starts > 1) { wrong = through; break; }
                        if (ends && !fars) { piece.shape = x.Current(); wrong.clear(); }
                    }
                }
                if (wrong.empty()) { made.push_back(std::move(piece)); why.clear(); break; }
                if (why.empty()) why = wrong;
            }
            if (!why.empty()) return failed(why);
        }
        return combine(in, std::move(made), how, step);
    });
}

double threadBore(double nominal) {
    const ThreadSize size{nominal, coarsePitch(nominal), 0};
    return size.major() + 0.05 * std::min(size.pitch, size.depth() / 0.541265877);
}

Outcome drill(const Body& in, const std::vector<gp_Ax1>& at, const HoleShape& h, const std::string& step) {
    if (in.empty()) return failed("There is no body yet.");
    if (at.empty()) return failed("Select where the hole goes.");
    const double sunk = h.head > 0 ? h.sunk > 0 ? h.sunk : h.head - h.radius : 0;
    if (h.length < sunk + 0.01) return failed("The hole has to be deeper than the room for the head.");
    return guarded("This hole cannot be made here.", [&]() -> Outcome {
        std::vector<Solid> made;
        for (size_t i = 0; i < at.size(); ++i) {
            const gp_Ax2 frame(at[i].Location(), at[i].Direction()); // z goes into the material; half of the section is turned around it
            std::vector<std::pair<Dot, const char*>> line{{{0, 0}, "top"}}; // corners, and what the edge from there makes
            if (h.head > 0 && h.sunk > 0) { line.push_back({{h.head, 0}, "head"}); line.push_back({{h.head, sunk}, "seat"}); line.push_back({{h.radius, sunk}, "wall"}); }
            else if (h.head > 0) { line.push_back({{h.head, 0}, "seat"}); line.push_back({{h.radius, sunk}, "wall"}); }
            else line.push_back({{h.radius, 0}, "wall"});
            line.push_back({{h.radius, h.length}, "floor"});
            line.push_back({{0, h.length + (h.tip ? h.radius / std::tan(59 * kPi / 180) : 0)}, ""}); // a drill of 118 degrees
            const auto place = [&](Dot d) { return frame.Location().Translated(gp_Vec(frame.XDirection()) * d.x + gp_Vec(frame.Direction()) * d.y); };
            BRepBuilderAPI_MakeWire wire;
            ProfileFace half;
            std::vector<TopoDS_Vertex> corners;
            for (const auto& [d, n] : line) corners.push_back(BRepBuilderAPI_MakeVertex(place(d)).Vertex());
            for (size_t k = 0; k < line.size(); ++k) {
                wire.Add(BRepBuilderAPI_MakeEdge(corners[k], corners[(k + 1) % line.size()]).Edge());
                if (*line[k].second) half.edges.push_back({wire.Edge(), "h" + std::to_string(i) + line[k].second});
            }
            half.face = BRepBuilderAPI_MakeFace(wire.Wire(), Standard_True).Face();
            BRepPrimAPI_MakeRevol turn(half.face, frame.Axis(), 2 * kPi);
            Solid solid{turn.Shape(), {}};
            nameSides(turn, half, step, solid.names);
            made.push_back(std::move(solid));
        }
        return combine(in, std::move(made), Combine::Cut, step);
    });
}

Outcome revolve(const Body& in, const std::vector<ProfileFace>& profiles, const gp_Ax1& axis, double from, double to, Combine how, const std::string& step) {
    if (profiles.empty()) return failed("Select a profile first.");
    const double angle = to - from;
    if (std::abs(angle) < 0.01 || std::abs(angle) > 360 + 1e-9) return failed("The angle can be from 0.01 to 360 degrees.");
    const bool full = std::abs(angle) > 360 - 1e-9;
    bool left = false, right = false; // of the axis
    for (const auto& p : profiles) {
        if (std::abs(gp_Vec(p.up).Dot(axis.Direction())) > 1e-6) return failed("The axis has to lie in the plane of the profile.");
        const gp_Vec side = gp_Vec(p.up).Crossed(axis.Direction());
        double low = 0, high = 0;
        for (TopExp_Explorer e(p.face, TopAbs_EDGE); e.More(); e.Next()) {
            const BRepAdaptor_Curve c(TopoDS::Edge(e.Current()));
            for (int i = 0; i <= 16; ++i) {
                const gp_Vec v(axis.Location(), c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * i / 16));
                if (std::abs(v.Dot(p.up)) > 1e-5) return failed("The axis has to lie in the plane of the profile.");
                low = std::min(low, v.Dot(side));
                high = std::max(high, v.Dot(side));
            }
        }
        if (low < -1e-5 && high > 1e-5) return failed("The profile crosses the axis.");
        (high > 1e-5 ? right : left) = true;
    }
    return guarded("This profile cannot be revolved.", [&] {
        std::vector<Solid> made;
        for (const auto& p : profiles) {
            gp_Trsf t;
            t.SetRotation(axis, full ? 0 : from * kPi / 180);
            const ProfileFace start = moved(p, t);
            BRepPrimAPI_MakeRevol turn = full ? BRepPrimAPI_MakeRevol(start.face, axis) : BRepPrimAPI_MakeRevol(start.face, axis, angle * kPi / 180);
            Solid s{turn.Shape(), {}};
            if (!full) { nameAll(turn.FirstShape(), step + ":start", s.names); nameAll(turn.LastShape(), step + ":end", s.names); }
            nameSides(turn, start, step, s.names);
            made.push_back(std::move(s));
        }
        std::vector<TopoDS_Face> flats;
        if (!(left && right)) for (const auto& p : profiles) flats.push_back(p.face);
        return combine(in, std::move(made), how, step, {}, flats);
    });
}

Outcome sweepAlong(const Body& in, const std::vector<ProfileFace>& profiles, const std::vector<TopoDS_Edge>& path, Combine how, const std::string& step) {
    if (profiles.empty()) return failed("Select a profile first.");
    if (path.empty()) return failed("Select a path.");
    return guarded("The profile cannot follow this path.", [&]() -> Outcome {
        BRepBuilderAPI_MakeWire connect;
        TopTools_ListOfShape edges;
        for (const auto& e : path) edges.Append(e);
        connect.Add(edges);
        if (!connect.IsDone()) return failed("The parts of the path are not connected.");
        TopoDS_Wire spine = connect.Wire();
        int used = 0;
        for (BRepTools_WireExplorer e(spine); e.More(); e.Next()) ++used;
        if (used != int(path.size())) return failed("The path must be one line without branches.");
        std::vector<Solid> made;
        for (const auto& p : profiles) {
            const gp_Pnt centre = middle(p.face);
            if (!spine.Closed() && pathGap(spine, centre, true) < pathGap(spine, centre, false)) spine.Reverse();
            const TopoDS_Wire outer = BRepTools::OuterWire(p.face);
            std::vector<TopoDS_Wire> wires{outer};
            for (TopoDS_Iterator w(p.face); w.More(); w.Next()) if (w.Value().ShapeType() == TopAbs_WIRE && !w.Value().IsSame(outer)) wires.push_back(TopoDS::Wire(w.Value()));
            Body whole;
            for (size_t i = 0; i < wires.size(); ++i) {
                BRepOffsetAPI_MakePipeShell pipe(spine);
                pipe.SetMode(Standard_False);
                pipe.SetTransitionMode(BRepBuilderAPI_RightCorner);
                pipe.Add(wires[i], Standard_False, Standard_False);
                if (!pipe.IsReady()) return failed("The profile cannot follow this path.");
                pipe.Build();
                if (!pipe.IsDone() || !pipe.MakeSolid()) return failed("The profile is too large for the bends of the path.");
                FaceNames names;
                if (!spine.Closed()) { nameAll(pipe.FirstShape(), step + ":start", names); nameAll(pipe.LastShape(), step + ":end", names); }
                nameSides(pipe, p, step, names);
                TopoDS_Shape solid = onlySolids(pipe.Shape());
                if (solid.IsNull()) return failed("The profile cannot follow this path.");
                if (volumeOf(solid) < 0) solid.Reverse();
                if (!sound(solid)) return failed("The profile is too large for the bends of the path.");
                if (i == 0) { whole = nameBody(solid, names, {}, step); continue; }
                const Outcome cut = combine(whole, {{solid, names}}, Combine::Cut, step);
                if (!cut.ok()) return cut;
                whole = cut.body;
            }
            FaceNames names;
            names.add(whole);
            made.push_back({whole.shape, names});
        }
        return combine(in, std::move(made), how, step);
    });
}

Outcome loft(const Body& in, const std::vector<ProfileFace>& profiles, bool ruled, Combine how, const std::string& step) {
    if (profiles.size() < 2) return failed("Select at least two profiles, one after the other.");
    return guarded("These profiles cannot be connected.", [&]() -> Outcome {
        BRepOffsetAPI_ThruSections through(Standard_True, ruled);
        for (const auto& p : profiles) {
            int wires = 0;
            for (TopoDS_Iterator w(p.face); w.More(); w.Next()) wires += w.Value().ShapeType() == TopAbs_WIRE;
            if (wires != 1) return failed("Profiles with holes cannot be connected yet.");
            through.AddWire(BRepTools::OuterWire(p.face));
        }
        through.Build();
        if (!through.IsDone()) return failed("These profiles cannot be connected.");
        Solid s{through.Shape(), {}};
        nameAll(through.FirstShape(), step + ":start", s.names);
        nameAll(through.LastShape(), step + ":end", s.names);
        for (const auto& [e, n] : profiles[0].edges) if (const TopoDS_Shape f = through.GeneratedFace(e); !f.IsNull() && f.ShapeType() == TopAbs_FACE) s.names.set(f, step + ":" + n);
        std::vector<Solid> made;
        made.push_back(std::move(s));
        return combine(in, std::move(made), how, step);
    });
}

Outcome shell(const Body& in, const std::vector<TopoDS_Face>& open, double thickness, const std::string& step) {
    if (in.empty()) return failed("There is no body yet.");
    if (open.empty()) return failed("Select the faces that should be open.");
    if (!(thickness > 0)) return failed("The thickness must be greater than zero.");
    return guarded("This thickness is not possible here. Try a smaller one.", [&]() -> Outcome {
        TopoDS_Compound all;
        BRep_Builder builder;
        builder.MakeCompound(all);
        FaceNames names, old;
        old.add(in);
        bool any = false;
        for (TopExp_Explorer s(in.shape, TopAbs_SOLID); s.More(); s.Next()) {
            TopTools_IndexedMapOfShape faces;
            TopExp::MapShapes(s.Current(), TopAbs_FACE, faces);
            TopTools_ListOfShape removed;
            for (const auto& f : open) if (faces.Contains(f)) removed.Append(f);
            if (removed.IsEmpty()) { builder.Add(all, s.Current()); continue; }
            const double before = volumeOf(s.Current());
            TopoDS_Shape hollow;
            // The kernel is fast, but beside rounded edges its walls can come out wrong. There they are cut out one by one.
            bool plain = true;
            for (int i = 1; i <= faces.Extent(); ++i) {
                const BRepAdaptor_Surface f(TopoDS::Face(faces(i)));
                plain = plain && (f.GetType() == GeomAbs_Plane || (f.GetType() == GeomAbs_Cylinder && f.LastUParameter() - f.FirstUParameter() > 2 * kPi - 1e-6));
            }
            const auto good = [&](const TopoDS_Shape& walls) { return !walls.IsNull() && sound(walls) && wallsAreRight(s.Current(), removed, walls, thickness); };
            if (!plain) if (hollow = wallsOf(s.Current(), removed, thickness); !good(hollow)) hollow = {};
            if (hollow.IsNull()) for (int i = 1; i <= faces.Extent(); ++i) // the kernel would never come to an end with it
                if (const auto* n = old.find(faces(i)); n && n->find(":thread") != std::string::npos) return failed("Make the shell before the thread.");
            for (const auto join : {GeomAbs_Intersection, GeomAbs_Arc}) {
                if (!hollow.IsNull()) break;
                try {
                    BRepOffsetAPI_MakeThickSolid make;
                    make.MakeThickSolidByJoin(s.Current(), removed, -thickness, 1e-4, BRepOffset_Skin, Standard_False, Standard_False, join, Standard_True);
                    if (!make.IsDone()) continue;
                    const TopoDS_Shape result = onlySolids(make.Shape());
                    if (!sound(result) || volumeOf(result) >= before * (1 - 1e-7) || !wallsAreRight(s.Current(), removed, result, thickness)) continue;
                    hollow = result;
                    for (int i = 1; i <= faces.Extent(); ++i) if (const auto* n = old.find(faces(i)))
                        for (const auto& f : make.Generated(faces(i))) if (f.ShapeType() == TopAbs_FACE) names.set(f, step + ":" + shortened(*n));
                    break;
                } catch (const Standard_Failure&) {
                }
            }
            if (hollow.IsNull() && plain) if (hollow = wallsOf(s.Current(), removed, thickness); !good(hollow)) hollow = {};
            if (hollow.IsNull()) return failed("This thickness is not possible here. Try a smaller one.");
            if (volumeOf(hollow) >= before * (1 - 1e-7)) return failed("Nothing would be hollow with this thickness. Try a smaller one.");
            for (TopExp_Explorer h(hollow, TopAbs_SOLID); h.More(); h.Next()) builder.Add(all, h.Current());
            any = true;
        }
        if (!any) return failed("Select the faces that should be open.");
        names.add(in);
        return {nameBody(onlySolids(all), names, in, step), {}};
    });
}

std::vector<double> shellLimits(const TopoDS_Shape& in) {
    std::vector<double> v;
    for (TopExp_Explorer s(in, TopAbs_SOLID); s.More(); s.Next()) {
        std::vector<gp_Pln> planes;
        std::vector<gp_Cylinder> rounds;
        for (TopExp_Explorer x(s.Current(), TopAbs_FACE); x.More(); x.Next()) {
            const BRepAdaptor_Surface f(TopoDS::Face(x.Current()), Standard_False);
            if (f.GetType() == GeomAbs_Plane && planes.size() < 200) planes.push_back(f.Plane());
            if (f.GetType() == GeomAbs_Cylinder && rounds.size() < 200) rounds.push_back(f.Cylinder());
        }
        const auto add = [&](double d) { v.push_back(d); v.push_back(d / 2); };
        for (size_t i = 0; i < planes.size(); ++i) for (size_t k = i + 1; k < planes.size(); ++k)
            if (planes[i].Axis().Direction().IsParallel(planes[k].Axis().Direction(), 1e-6)) add(planes[i].Distance(planes[k].Location()));
        for (size_t i = 0; i < rounds.size(); ++i) {
            v.push_back(rounds[i].Radius());
            for (size_t k = i + 1; k < rounds.size(); ++k) if (rounds[i].Axis().IsCoaxial(rounds[k].Axis(), 1e-6, 1e-6)) add(std::abs(rounds[i].Radius() - rounds[k].Radius()));
        }
    }
    std::sort(v.begin(), v.end());
    v.erase(std::unique(v.begin(), v.end(), [](double a, double b) { return b - a < 0.02; }), v.end());
    v.erase(v.begin(), std::find_if(v.begin(), v.end(), [](double d) { return d > 0.02; }));
    return v;
}

Outcome fillet(const Body& in, const std::vector<TopoDS_Edge>& edges, double radius, const std::string& step) {
    if (in.empty() || edges.empty()) return failed("Select an edge first.");
    const OpResult r = filletEdges(in.shape, edges, radius);
    if (!r.ok) return failed(r.error);
    FaceNames same;
    same.add(in);
    return {nameBody(r.shape, same, in, step), {}};
}

Outcome chamfer(const Body& in, const std::vector<TopoDS_Edge>& edges, double distance, const std::string& step) {
    if (in.empty() || edges.empty()) return failed("Select an edge first.");
    if (!(distance > 0)) return failed("The distance must be greater than zero.");
    const char* sorry = "This size is not possible for the selected edges. Try a smaller one.";
    return guarded(sorry, [&]() -> Outcome {
        const FlatLines lines(in.shape);
        BRepFilletAPI_MakeChamfer make(in.shape);
        for (const auto& e : edges) make.Add(distance, e);
        make.Build();
        if (!make.IsDone()) return failed(sorry);
        const TopoDS_Shape result = onlySolids(make.Shape());
        if (!sound(result) || std::abs(volumeOf(result) - volumeOf(in.shape)) < 1e-9) return failed(sorry);
        FaceNames same;
        same.add(in);
        return {nameBody(result, same, in, step), {}};
    });
}

namespace {
// The bodies that the faces belong to, by their keys
std::vector<std::string> owners(const Body& in, const std::vector<TopoDS_Face>& of) {
    std::vector<std::string> keys, all = bodyKeys(in);
    TopTools_IndexedMapOfShape solids;
    if (!in.empty()) TopExp::MapShapes(in.shape, TopAbs_SOLID, solids);
    for (int i = 1; i <= solids.Extent(); ++i) {
        TopTools_IndexedMapOfShape faces;
        TopExp::MapShapes(solids(i), TopAbs_FACE, faces);
        if (std::any_of(of.begin(), of.end(), [&](const TopoDS_Face& f) { return faces.Contains(f); })) keys.push_back(all[size_t(i - 1)]);
    }
    return keys;
}
// The bodies with these keys make room for `made`; the others keep their order, and so the keys of all stay the same.
Body replaced(const Body& in, const std::vector<std::string>& gone, const Body& made) {
    const auto keys = bodyKeys(in);
    TopTools_IndexedMapOfShape solids, faces;
    TopExp::MapShapes(in.shape, TopAbs_SOLID, solids);
    TopoDS_Compound all;
    BRep_Builder builder;
    builder.MakeCompound(all);
    bool placed = false;
    const auto put = [&] { if (!placed) for (TopExp_Explorer s(made.shape, TopAbs_SOLID); s.More(); s.Next()) builder.Add(all, s.Current()); placed = true; };
    for (size_t i = 0; i < keys.size(); ++i) if (std::find(gone.begin(), gone.end(), keys[i]) == gone.end()) builder.Add(all, solids(int(i) + 1)); else put();
    put();
    FaceNames known;
    known.add(in);
    known.add(made);
    Body out{onlySolids(all), {}};
    TopExp::MapShapes(out.shape, TopAbs_FACE, faces);
    for (int i = 1; i <= faces.Extent(); ++i) { const auto* n = known.find(faces(i)); out.names.push_back(n ? *n : "0:?"); }
    return out;
}
Body only(const Body& in, const std::vector<std::string>& keys);
gp_Trsf turned(const gp_Pnt& around, const gp_Vec& degrees) {
    gp_Trsf x, y, z;
    x.SetRotation(gp_Ax1(around, gp::DX()), degrees.X() * kPi / 180);
    y.SetRotation(gp_Ax1(around, gp::DY()), degrees.Y() * kPi / 180);
    z.SetRotation(gp_Ax1(around, gp::DZ()), degrees.Z() * kPi / 180);
    return z * y * x;
}
gp_Trsf shifted(const gp_Vec& by) { gp_Trsf t; t.SetTranslation(by); return t; }
// The same geometry at another place: nothing to check or to cut into triangles again. New names when it is a copy.
Body placed(const Body& of, const gp_Trsf& where, bool copy, const std::string& step) {
    BRepBuilderAPI_Transform moved(of.shape, where, Standard_False);
    if (moved.Shape().IsNull()) return {};
    FaceNames names;
    TopTools_IndexedMapOfShape faces;
    TopExp::MapShapes(of.shape, TopAbs_FACE, faces);
    for (int i = 1; i <= faces.Extent(); ++i) names.set(moved.ModifiedShape(faces(i)), copy ? step + ":" + shortened(of.names[size_t(i - 1)]) : of.names[size_t(i - 1)]);
    return nameBody(onlySolids(moved.Shape()), names, {}, step);
}
Body only(const Body& in, const std::vector<std::string>& keys) {
    std::vector<std::string> others;
    for (const auto& k : bodyKeys(in)) if (std::find(keys.begin(), keys.end(), k) == keys.end()) others.push_back(k);
    return without(in, others);
}
// Puts the thread in the place of the smooth round face of the notch that was made for it. Only the outlines of the
// flat faces at its ends change, so nothing has to be intersected. Empty when the ends are of another kind.
// Where a thread goes: `smooth` is the radius of the round wall that it replaces, `area` what it adds to the volume.
struct ThreadPlace { gp_Ax2 at; double big, small, flat, smooth, pitch, length, area, taken; bool hole, fill; };
// By how much the volume grew where threads were put. Each face is measured from the thread that it is nearest to: seen from
// far away the small errors of its splines weigh more than a thin thread. That is right for several threads too, because
// the walls of a thread are closed all around its axis, so what they add is the same from everywhere.
double grown(const Body& was, const Body& is, const std::vector<ThreadPlace>& places) {
    TopTools_IndexedMapOfShape before, after;
    TopExp::MapShapes(was.shape, TopAbs_FACE, before);
    TopExp::MapShapes(is.shape, TopAbs_FACE, after);
    std::vector<gp_Pnt> middles;
    for (const auto& p : places) middles.push_back(p.at.Location().Translated(gp_Vec(p.at.Direction()) * (p.length / 2)));
    // The same thread is measured once, also when the next step has it at another place
    struct Known { TopoDS_Shape face; gp_Pnt from; double part; };
    static thread_local std::list<Known> known;
    struct Look { TopoDS_Face face; gp_Pnt from; double sign, part = 0; bool spline = false; int like = -1; };
    std::vector<Look> looks;
    const auto differ = [&](const TopTools_IndexedMapOfShape& of, const TopTools_IndexedMapOfShape& other, double sign) {
        for (int i = 1; i <= of.Extent(); ++i) if (!other.Contains(of(i))) {
            const TopoDS_Face f = TopoDS::Face(of(i));
            const BRepAdaptor_Surface s(f, Standard_False);
            gp_Pnt from = middles[0];
            if (middles.size() > 1 && s.GetType() != GeomAbs_Plane) {
                const gp_Pnt on = s.GetType() == GeomAbs_Cylinder ? s.Cylinder().Axis().Location() : s.Value((s.FirstUParameter() + s.LastUParameter()) / 2, (s.FirstVParameter() + s.LastVParameter()) / 2);
                double least = 1e300;
                for (size_t k = 0; k < places.size(); ++k) if (const double d = gp_Lin(places[k].at.Axis()).Distance(on); d < least - 1e-6 || (d < least + 1e-6 && on.Distance(middles[k]) < on.Distance(from))) { least = d; from = middles[k]; }
            }
            looks.push_back({f, from, sign});
            Look& l = looks.back();
            l.spline = s.GetType() == GeomAbs_BSplineSurface;
        }
    };
    differ(after, before, 1);
    differ(before, after, -1);
    const auto own = [](const Look& l) { return l.from.Transformed(l.face.Location().Transformation().Inverted()); };
    std::vector<int> todo;
    for (int i = 0; i < int(looks.size()); ++i) {
        Look& l = looks[size_t(i)];
        const auto same = [&](const TopoDS_Shape& f, const gp_Pnt& from) { return f.TShape() == l.face.TShape() && f.Orientation() == l.face.Orientation() && from.Distance(own(l)) < 1e-6; };
        if (l.spline) {
            if (const auto k = std::find_if(known.begin(), known.end(), [&](const Known& k) { return same(k.face, k.from); }); k != known.end()) { l.part = k->part; continue; }
            for (const int k : todo) if (looks[size_t(k)].spline && same(looks[size_t(k)].face, own(looks[size_t(k)]))) { l.like = k; break; }
            if (l.like >= 0) continue;
        }
        todo.push_back(i);
    }
    std::atomic<bool> bad{false};
    OSD_Parallel::For(0, int(todo.size()), [&](int k) {
        Look& l = looks[size_t(todo[size_t(k)])];
        try {
            BRepGProp_Face on(l.face);
            BRepGProp_Domain borders(l.face);
            l.part = BRepGProp_Vinert(on, borders, l.from).Mass();
        } catch (const Standard_Failure&) { bad = true; }
    }, todo.size() < 3);
    if (bad) return 0;
    double sum = 0;
    for (auto& l : looks) sum += l.sign * (l.like < 0 ? l.part : looks[size_t(l.like)].part);
    for (const int k : todo) if (const Look& l = looks[size_t(k)]; l.spline) known.push_front({l.face, own(l), l.part});
    while (known.size() > 40) known.pop_back();
    return sum;
}
// Puts the threads in the place of their round walls, all at once: each flat face around them is made and looked at only once.
Body threaded(const Body& notch, const std::vector<ThreadPlace>& places, bool left, const std::string& step, int& count) {
    TopTools_IndexedMapOfShape faces, circles; // the circles where the walls end, and the outlines that come there
    TopExp::MapShapes(notch.shape, TopAbs_FACE, faces);
    TopTools_IndexedDataMapOfShapeListOfShape around;
    TopExp::MapShapesAndAncestors(notch.shape, TopAbs_EDGE, TopAbs_FACE, around);
    std::vector<TopoDS_Wire> outlines;
    std::vector<TopoDS_Shape> flats;
    std::vector<std::pair<TopoDS_Shape, TopoDS_Shape>> walls; // and the threads
    BRep_Builder builder;
    // Equal threads are one shape at several places, which is checked, measured and shown much sooner.
    struct Kept { ThreadPlace like; bool left; TopoDS_Shape skin; TopTools_ListOfShape ends[2]; };
    // Also those of the last few steps, because the next hole of a part mostly has the same thread. Parts are worked on by several threads of the app.
    static thread_local std::list<Kept> kept;
    for (const auto& p : places) {
        const ThreadSides sides = threadSides(p.big, p.small, p.flat, p.pitch, p.length, left);
        if (!sides.ok()) return {};
        TopoDS_Shape old;
        for (int i = 1; i <= faces.Extent() && old.IsNull(); ++i) {
            const BRepAdaptor_Surface s(TopoDS::Face(faces(i)));
            if (s.GetType() != GeomAbs_Cylinder || std::abs(s.Cylinder().Radius() - p.smooth) > 1e-6 || std::abs(s.LastVParameter() - s.FirstVParameter() - p.length) > 1e-6) continue;
            const gp_Pnt middle = s.Cylinder().Axis().Location().Translated(gp_Vec(s.Cylinder().Axis().Direction()) * ((s.FirstVParameter() + s.LastVParameter()) / 2));
            if (middle.Distance(p.at.Location().Translated(gp_Vec(p.at.Direction()) * (p.length / 2))) < 1e-5) old = faces(i);
        }
        if (old.IsNull()) return {};
        gp_Trsf t;
        t.SetTransformation(gp_Ax3(p.at), gp_Ax3());
        auto same = std::find_if(kept.begin(), kept.end(), [&](const Kept& k) { return k.left == left && k.like.big == p.big && k.like.small == p.small && k.like.flat == p.flat && k.like.pitch == p.pitch && k.like.length == p.length; });
        if (same == kept.end()) {
            BRepBuilderAPI_Transform there(sides.shell, t, Standard_True);
            Kept k{p, left, there.Shape(), {}};
            for (int end : {0, 1}) for (TopExp_Explorer o(sides.ends[end], TopAbs_EDGE); o.More(); o.Next()) k.ends[end].Append(there.ModifiedShape(o.Current()));
            if (kept.size() > 7) kept.pop_back();
            same = kept.insert(kept.begin(), std::move(k));
        }
        gp_Trsf first;
        first.SetTransformation(gp_Ax3(same->like.at), gp_Ax3());
        const TopLoc_Location by = same->like.at.IsCoplanar(p.at, 0, 0) && same->like.at.Location().IsEqual(p.at.Location(), 0) && same->like.at.XDirection().IsEqual(p.at.XDirection(), 0) ? TopLoc_Location() : TopLoc_Location(t * first.Inverted());
        TopoDS_Shape ends[2];
        int found = 0;
        for (TopExp_Explorer e(old, TopAbs_EDGE); e.More(); e.Next()) {
            const BRepAdaptor_Curve c(TopoDS::Edge(e.Current()));
            if (c.GetType() != GeomAbs_Circle) continue;
            if (found == 2) return {};
            TopoDS_Shape flat;
            for (const auto& f : around.FindFromKey(e.Current())) if (!f.IsSame(old)) flat = f;
            if (flat.IsNull() || BRepAdaptor_Surface(TopoDS::Face(flat)).GetType() != GeomAbs_Plane || circles.Contains(e.Current())) return {};
            const int end = c.Circle().Location().Distance(p.at.Location()) > p.length / 2;
            TopTools_ListOfShape edges;
            for (const auto& o : same->ends[end]) edges.Append(o.Moved(by));
            BRepBuilderAPI_MakeWire outline;
            outline.Add(edges);
            if (!outline.IsDone()) return {};
            circles.Add(e.Current());
            outlines.push_back(outline.Wire());
            ends[found++] = flat;
            if (std::none_of(flats.begin(), flats.end(), [&](const TopoDS_Shape& f) { return f.IsSame(flat); })) flats.push_back(flat);
        }
        if (found != 2 || ends[0].IsSame(ends[1])) return {};
        TopoDS_Shape skin = same->skin.Moved(by);
        if (p.hole) skin.Reverse();
        walls.push_back({old, skin});
    }
    std::vector<std::pair<TopoDS_Shape, TopoDS_Shape>> changed;
    int put = 0;
    for (const auto& flat : flats) {
        const TopoDS_Shape forward = flat.Oriented(TopAbs_FORWARD);
        TopoDS_Shape made = forward.EmptyCopied();
        for (TopoDS_Iterator w(forward); w.More(); w.Next()) {
            TopTools_IndexedMapOfShape its;
            TopExp::MapShapes(w.Value(), TopAbs_EDGE, its);
            int which = 0;
            for (int k = 1; k <= its.Extent(); ++k) which = std::max(which, circles.FindIndex(its(k)));
            if (which && its.Extent() != 1) return {};
            put += which > 0;
            builder.Add(made, which ? TopoDS_Shape(outlines[size_t(which - 1)]) : w.Value());
        }
        ShapeFix_Face right(TopoDS::Face(made));
        right.FixOrientation();
        made = right.Face().Oriented(flat.Orientation());
        if (!wellFormed(made)) return {};
        changed.push_back({flat, made});
    }
    if (put != circles.Extent()) return {};
    FaceNames names;
    names.add(notch);
    for (const auto& [from, to] : changed) names.set(to, *names.find(from));
    for (const auto& [old, skin] : walls) for (TopExp_Explorer f(skin, TopAbs_FACE); f.More(); f.Next()) names.set(f.Current(), step + ":thread" + std::to_string(count++));
    TopoDS_Compound all;
    builder.MakeCompound(all);
    for (TopExp_Explorer body(notch.shape, TopAbs_SOLID); body.More(); body.Next()) {
        TopoDS_Solid solid;
        builder.MakeSolid(solid);
        for (TopExp_Explorer s(body.Current(), TopAbs_SHELL); s.More(); s.Next()) {
            TopoDS_Shell shell;
            builder.MakeShell(shell);
            for (TopExp_Explorer f(s.Current(), TopAbs_FACE); f.More(); f.Next()) {
                TopoDS_Shape face = f.Current(), skin;
                for (const auto& [old, thread] : walls) if (face.IsSame(old)) skin = thread;
                if (!skin.IsNull()) { for (TopExp_Explorer x(skin, TopAbs_FACE); x.More(); x.Next()) builder.Add(shell, x.Current()); continue; }
                for (const auto& [from, to] : changed) if (face.IsSame(from)) { face = to; break; }
                builder.Add(shell, face);
            }
            shell.Closed(Standard_True);
            builder.Add(solid, shell);
        }
        builder.Add(all, solid);
    }
    const TopoDS_Shape result = onlySolids(all);
    if (!sound(result)) return {};
    return nameBody(result, names, notch, step);
}
} // namespace

gp_Pnt middleOf(const Body& in, const std::vector<TopoDS_Face>& of) { return middleOf(only(in, owners(in, of)).shape); }
gp_Pnt middleOf(const TopoDS_Shape& shape) {
    Bnd_Box box;
    if (!shape.IsNull()) BRepBndLib::AddOptimal(shape, box, Standard_False, Standard_False);
    if (box.IsVoid()) return {};
    const gp_Pnt a = box.CornerMin(), b = box.CornerMax();
    return gp_Pnt((a.X() + b.X()) / 2, (a.Y() + b.Y()) / 2, (a.Z() + b.Z()) / 2);
}
Outcome move(const Body& in, const std::vector<TopoDS_Face>& of, const gp_Vec& by, const gp_Vec& turn, bool copy, const std::string& step) {
    if (in.empty() || of.empty()) return failed("Select a body first.");
    if (by.Magnitude() < 1e-7 && turn.Magnitude() < 1e-7) return copy ? failed("The copy would be at the same place.") : Outcome{in, {}};
    return guarded("This body cannot be moved.", [&]() -> Outcome {
        const auto keys = owners(in, of);
        const Body moving = only(in, keys);
        if (moving.empty()) return failed("Select a body first.");
        const Body there = placed(moving, shifted(by) * turned(middleOf(moving.shape), turn), copy, step);
        if (there.empty()) return failed("This body cannot be moved.");
        return {copy ? together(in, there) : replaced(in, keys, there), {}};
    });
}
Outcome insertPart(const Body& in, const Body& part, const gp_Vec& by, const gp_Vec& turn, const std::string& step) {
    const char* sorry = "This part cannot be inserted.";
    return guarded(sorry, [&]() -> Outcome {
        const Body there = placed(part, shifted(by) * turned(middleOf(part.shape), turn), true, step);
        return there.empty() ? failed(sorry) : Outcome{together(in, there), {}};
    });
}

// ---- putting parts together ------------------------------------------------------------

std::vector<std::string> bodiesAt(const Body& in, const TopoDS_Shape& picked) {
    std::vector<std::string> keys, all = bodyKeys(in);
    TopTools_IndexedMapOfShape solids;
    if (!in.empty()) TopExp::MapShapes(in.shape, TopAbs_SOLID, solids);
    for (int i = 1; i <= solids.Extent(); ++i) {
        TopTools_IndexedMapOfShape its;
        TopExp::MapShapes(solids(i), picked.ShapeType(), its);
        if (its.Contains(picked)) keys.push_back(all[size_t(i - 1)]);
    }
    return keys;
}
bool seatOn(const Body& body, const TopoDS_Shape& picked, Seat& seat) {
    if (picked.ShapeType() == TopAbs_FACE) {
        const TopoDS_Face& face = TopoDS::Face(picked);
        if (ProfileFace p; profileFace(body, face, p)) { // the middle of the box around it, as it lies: a hole in it changes nothing
            const gp_Ax3 plane = gp_Ax3(gp_Pnt(), p.up);
            gp_Trsf flat;
            flat.SetTransformation(gp_Ax3(), plane);
            Bnd_Box box;
            BRepBndLib::AddOptimal(BRepBuilderAPI_Transform(face, flat, Standard_False).Shape(), box, Standard_False, Standard_False);
            if (box.IsVoid()) return false;
            const gp_Pnt a = box.CornerMin(), b = box.CornerMax();
            seat = {gp_Pnt((a.X() + b.X()) / 2, (a.Y() + b.Y()) / 2, (a.Z() + b.Z()) / 2).Transformed(flat.Inverted()), p.up, false, true};
            return true;
        }
        const BRepAdaptor_Surface s(face);
        const auto type = s.GetType();
        gp_Ax1 axis;
        if (type == GeomAbs_Cylinder) axis = s.Cylinder().Axis();
        else if (type == GeomAbs_Cone) axis = s.Cone().Axis();
        else if (type == GeomAbs_Torus) axis = s.Torus().Axis();
        else if (type == GeomAbs_SurfaceOfRevolution) axis = s.AxeOfRevolution();
        else return false;
        const gp_Vec way(axis.Direction());
        seat = {axis.Location().Translated(way * gp_Vec(axis.Location(), middleOf(face)).Dot(way)), axis.Direction(), true, false};
        return true;
    }
    if (picked.ShapeType() != TopAbs_EDGE) return false;
    const BRepAdaptor_Curve c(TopoDS::Edge(picked));
    if (c.GetType() == GeomAbs_Line) {
        seat = {c.Value((c.FirstParameter() + c.LastParameter()) / 2), c.Line().Direction(), true, false};
        return true;
    }
    if (c.GetType() != GeomAbs_Circle) return false;
    seat = {c.Circle().Location(), c.Circle().Axis().Direction(), false, false};
    TopTools_IndexedDataMapOfShapeListOfShape around;
    if (!body.empty()) TopExp::MapShapesAndAncestors(body.shape, TopAbs_EDGE, TopAbs_FACE, around);
    if (around.Contains(picked)) for (const auto& f : around.FindFromKey(picked)) // the end of a pin or the rim of a hole: up is out of the flat face
        if (ProfileFace p; profileFace(body, TopoDS::Face(f), p) && p.up.IsParallel(seat.up, 1e-6)) { seat.up = p.up; seat.out = true; }
    return true;
}
Outcome align(const Body& in, const std::vector<TopoDS_Face>& of, const Seat& from, const Seat& to, const Fit& fit, const std::string& step) {
    const char* sorry = "This body cannot be moved.";
    return guarded(sorry, [&]() -> Outcome {
        const auto keys = owners(in, of);
        const Body moving = only(in, keys);
        if (moving.empty()) return failed("Select a body first.");
        // Faces look at each other. Axes have no front: the part is turned as little as possible.
        const bool against = from.out && to.out ? true : from.up.Dot(to.up) < 0;
        const gp_Dir aim = against != fit.flip ? to.up.Reversed() : to.up;
        gp_Trsf turn, spin;
        if (from.up.IsOpposite(aim, 1e-9)) turn.SetRotation(gp_Ax1(from.at, std::abs(aim.Z()) < 0.9 ? gp_Dir(gp_Vec(gp::DZ()) - gp_Vec(aim) * aim.Z()) : gp_Dir(gp_Vec(gp::DX()) - gp_Vec(aim) * aim.X())), kPi); // over, but standing if it can
        else if (!from.up.IsEqual(aim, 1e-12)) turn.SetRotation(gp_Ax1(from.at, from.up.Crossed(aim)), from.up.Angle(aim));
        spin.SetRotation(gp_Ax1(from.at, to.up), fit.angle * kPi / 180);
        const gp_Vec up(to.up);
        const double along = gp_Vec(to.at, from.at).Dot(up);
        gp_Pnt there = to.at.Translated(up * fit.offset);
        if (from.line || to.line) there.Translate(up * along);              // it stays where it is along the axis
        else if (fit.touch) there = from.at.Translated(up * (fit.offset - along)); // and here beside it
        const Body put = placed(moving, shifted(gp_Vec(from.at, there)) * spin * turn, false, step);
        return put.empty() ? failed(sorry) : Outcome{replaced(in, keys, put), {}};
    });
}

Outcome carry(const Body& in, const std::vector<std::string>& keys, const gp_Trsf& where, const std::string& step) {
    const char* sorry = "This body cannot be moved.";
    return guarded(sorry, [&]() -> Outcome {
        const Body moving = only(in, keys);
        if (moving.empty()) return failed("Select a body first.");
        const Body put = placed(moving, where, false, step);
        return put.empty() ? failed(sorry) : Outcome{replaced(in, keys, put), {}};
    });
}

Outcome repeat(const Body& in, const std::vector<TopoDS_Face>& of, const std::vector<gp_Trsf>& places, bool join, const std::string& step) {
    const char* sorry = "The copies cannot be made.";
    if (in.empty() || of.empty()) return failed("Select a body first.");
    return guarded(sorry, [&]() -> Outcome {
        const auto keys = owners(in, of);
        const Body one = only(in, keys);
        if (one.empty()) return failed("Select a body first.");
        TopTools_IndexedMapOfShape faces;
        TopExp::MapShapes(one.shape, TopAbs_FACE, faces);
        std::vector<Solid> copies;
        TopoDS_Compound all;
        BRep_Builder builder;
        builder.MakeCompound(all);
        FaceNames names;
        for (size_t k = 0; k < places.size(); ++k) {
            BRepBuilderAPI_Transform moved(one.shape, places[k], join);
            const bool same = !join && places[k].VectorialPart().Determinant() > 0; // not mirrored
            const auto called = [&](int i) { return step + ":" + std::to_string(k + 2) + "." + shortened(one.names[size_t(i - 1)]); };
            for (TopExp_Explorer s(moved.Shape(), TopAbs_SOLID); s.More(); s.Next()) {
                Solid copy{s.Current(), {}};
                if (!same && volumeOf(copy.shape) < 0) copy.shape.Reverse(); // a mirrored one
                if (!same && !join && !sound(copy.shape)) return failed(sorry); // when joined, the whole is checked
                if (join) for (int i = 1; i <= faces.Extent(); ++i) copy.names.set(moved.ModifiedShape(faces(i)), called(i));
                builder.Add(all, copy.shape);
                copies.push_back(std::move(copy));
            }
            if (!join) for (int i = 1; i <= faces.Extent(); ++i) names.set(moved.ModifiedShape(faces(i)), called(i));
        }
        if (copies.empty()) return failed(sorry);
        if (!join) return {together(in, nameBody(onlySolids(all), names, {}, step)), {}};
        const Outcome joined = combine(one, copies, Combine::Join, step, one.shape);
        return joined.ok() ? Outcome{replaced(in, keys, joined.body), {}} : joined;
    });
}
ProfileFace profileAt(const ProfileFace& p, const gp_Trsf& where, const std::string& mark) {
    ProfileFace r = moved(p, where);
    r.up = p.up.Transformed(where);
    for (auto& e : r.edges) e.second = mark + e.second;
    return r;
}
Outcome stamp(const Body& in, const Body& tool, const std::vector<gp_Trsf>& places, Combine how, const std::string& step) {
    return guarded("The copies cannot be made.", [&]() -> Outcome {
        TopTools_IndexedMapOfShape faces;
        TopExp::MapShapes(tool.shape, TopAbs_FACE, faces);
        std::vector<Solid> copies;
        for (size_t k = 0; k < places.size(); ++k) {
            BRepBuilderAPI_Transform moved(tool.shape, places[k], Standard_True);
            FaceNames names;
            for (int i = 1; i <= faces.Extent(); ++i) names.set(moved.ModifiedShape(faces(i)), step + ":" + std::to_string(k + 2) + "." + shortened(tool.names[size_t(i - 1)]));
            copies.push_back({moved.Shape(), std::move(names)});
        }
        return combine(in, std::move(copies), how, step);
    });
}

Outcome draft(const Body& in, const std::vector<TopoDS_Face>& faces, const gp_Pln& neutral, const gp_Dir& pull, double degrees, const std::string& step) {
    if (in.empty() || faces.empty()) return failed("Select the faces to lean.");
    if (std::abs(degrees) < 1e-6) return failed("The angle is zero.");
    const char* sorry = "These faces cannot lean this much. Try a smaller angle, or fewer faces.";
    return guarded(sorry, [&]() -> Outcome {
        const auto keys = owners(in, faces);
        Body out = in;
        for (const auto& key : keys) { // each body is one of its own
            const Body one = only(out, {key});
            TopTools_IndexedMapOfShape own;
            TopExp::MapShapes(one.shape, TopAbs_FACE, own);
            BRepOffsetAPI_DraftAngle lean(one.shape);
            for (const auto& f : faces) {
                const int at = own.FindIndex(f);
                if (!at) continue;
                const BRepAdaptor_Surface s(f, Standard_False);
                if (s.GetType() != GeomAbs_Plane && s.GetType() != GeomAbs_Cylinder && s.GetType() != GeomAbs_Cone) return failed("Only flat and round faces can lean.");
                if (s.GetType() == GeomAbs_Plane && s.Plane().Axis().Direction().IsParallel(pull, 1e-6)) return failed("A face that lies along the neutral plane cannot lean.");
                lean.Add(TopoDS::Face(own(at)), pull, degrees * kPi / 180, neutral);
                if (!lean.AddDone()) return failed(sorry);
            }
            lean.Build();
            if (!lean.IsDone()) return failed(sorry);
            const TopoDS_Shape result = onlySolids(lean.Shape());
            if (!sound(result)) return failed(sorry);
            FaceNames names;
            follow(lean, one, names);
            out = replaced(out, {key}, nameBody(result, names, one, step));
        }
        return {out, {}};
    });
}

Outcome rib(const Body& in, const std::vector<TopoDS_Edge>& line, const gp_Dir& up, double from, double to, bool otherSide, const std::string& step) {
    if (in.empty()) return failed("There is no body yet.");
    if (line.empty()) return failed("Select a line of a sketch.");
    const char* sorry = "The rib does not meet the body on every side. Move the line, or choose the other side.";
    return guarded(sorry, [&]() -> Outcome {
        BRepBuilderAPI_MakeWire connect;
        TopTools_ListOfShape edges;
        for (const auto& e : line) edges.Append(e);
        connect.Add(edges);
        if (!connect.IsDone()) return failed("The lines are not connected.");
        std::vector<TopoDS_Edge> chain;
        for (BRepTools_WireExplorer e(connect.Wire()); e.More(); e.Next()) chain.push_back(e.Current());
        if (chain.size() != line.size() || connect.Wire().Closed()) return failed("The line of a rib must be open and have no branches.");
        // Where the chain begins and ends, and which way it goes there
        const auto tip = [&](const TopoDS_Edge& e, bool end, gp_Pnt& at, gp_Vec& way) {
            const BRepAdaptor_Curve c(e);
            const bool back = e.Orientation() == TopAbs_REVERSED;
            c.D1(end != back ? c.LastParameter() : c.FirstParameter(), at, way);
            if (back) way.Reverse();
            way.Normalize();
        };
        gp_Pnt a, b;
        gp_Vec wa, wb;
        tip(chain.front(), false, a, wa);
        tip(chain.back(), true, b, wb);
        if (a.Distance(b) < 1e-4) return failed("The line of a rib must be open and have no branches.");
        gp_Dir side = gp_Dir(gp_Vec(up).Crossed(gp_Vec(a, b)));
        Bnd_Box box;
        BRepBndLib::Add(in.shape, box, Standard_False);
        const gp_Pnt low = box.CornerMin(), high = box.CornerMax();
        GProp_GProps weight;
        BRepGProp::VolumeProperties(in.shape, weight);
        const gp_Pnt mid = weight.CentreOfMass();
        // To where the body is: a look from the middle of the line tells it, or else where most of it lies
        IntCurvesFace_ShapeIntersector ray;
        ray.Load(in.shape, 1e-6);
        const auto meets = [&](const gp_Dir& way) {
            const BRepAdaptor_Curve c(chain[chain.size() / 2]);
            ray.Perform(gp_Lin(c.Value((c.FirstParameter() + c.LastParameter()) / 2).Translated(gp_Vec(up) * ((from + to) / 2)), way), 1e-3, low.Distance(high) + mid.Distance(a));
            return ray.IsDone() && ray.NbPnt() > 0;
        };
        const bool here = meets(side), there = meets(side.Reversed());
        if ((here == there ? gp_Vec(a, mid).Dot(side) < 0 : there) != otherSide) side.Reverse();
        const double far = 2 * low.Distance(high) + mid.Distance(a) + mid.Distance(b) + 10;
        const gp_Vec lift = gp_Vec(up) * from;
        // Only as long as to the next wall, so that the kernel leaves out what lies farther away, such as a thread
        const auto next = [&](const gp_Pnt& p, const gp_Vec& way) {
            double most = 0;
            for (const double h : {from, (from + to) / 2, to}) {
                ray.Perform(gp_Lin(p.Translated(gp_Vec(up) * h), gp_Dir(way)), 1e-3, far);
                double least = far;
                if (ray.IsDone()) for (int i = 1; i <= ray.NbPnt(); ++i) least = std::min(least, ray.WParameter(i));
                most = std::max(most, least);
            }
            return std::min(far, 1.5 * most + 2 * (to - from) + 1);
        };
        const double near[2] = {next(a, wa.Reversed()), next(b, wb)};
        const auto attempt = [&](double before, double after) -> Outcome {
        const bool longest = before == far && after == far;
        const gp_Pnt a0 = a.Translated(wa * -before), b0 = b.Translated(wb * after);
        double least = 0; // the whole outline must lie before the far line
        for (const auto& p : {a0, b0}) least = std::max(least, gp_Vec(a, p).Dot(side));
        const double deep = least + far;
        const auto below = [&](const gp_Pnt& p) { return p.Translated(gp_Vec(side) * (deep - gp_Vec(a, p).Dot(side))); };
        const gp_Pnt a1 = below(a0), b1 = below(b0);
        BRepBuilderAPI_MakeWire outline;
        const auto straight = [&](const gp_Pnt& p, const gp_Pnt& q) { outline.Add(BRepBuilderAPI_MakeEdge(p, q).Edge()); };
        straight(a0, a);
        for (const auto& e : chain) outline.Add(e);
        straight(b, b0); straight(b0, b1); straight(b1, a1); straight(a1, a0);
        if (!outline.IsDone()) return failed(sorry);
        const BRepBuilderAPI_MakeFace face(outline.Wire(), Standard_True);
        if (!face.IsDone()) return failed(sorry);
        ProfileFace flat{face.Face(), up, {}};
        int n = 0;
        for (BRepTools_WireExplorer e(outline.Wire()); e.More(); e.Next()) flat.edges.push_back({e.Current(), "t" + std::to_string(n++)});
        gp_Trsf t;
        t.SetTranslation(lift);
        const ProfileFace start = moved(flat, t);
        BRepPrimAPI_MakePrism prism(start.face, gp_Vec(up) * (to - from));
        FaceNames sides;
        nameAll(prism.FirstShape(), step + ":start", sides);
        nameAll(prism.LastShape(), step + ":end", sides);
        nameSides(prism, start, step, sides);
        TopoDS_Shape slab = prism.Shape();
        if (volumeOf(slab) < 0) slab.Reverse();
        const Body whole = nameBody(slab, sides, {}, step);
        TopTools_ListOfShape of, by;
        of.Append(whole.shape);
        by.Append(in.shape);
        BRepAlgoAPI_Cut cut;
        cut.SetArguments(of);
        cut.SetTools(by);
        trust(cut, of, by);
        cut.Build();
        if (!cut.IsDone()) return failed(sorry);
        FaceNames names;
        follow(cut, whole, names);
        // The piece that lies right under the line
        const BRepAdaptor_Curve c(chain[chain.size() / 2]);
        const gp_Pnt under = c.Value((c.FirstParameter() + c.LastParameter()) / 2).Translated(gp_Vec(side) * 1e-3 + gp_Vec(up) * ((from + to) / 2));
        for (TopExp_Explorer s(cut.Shape(), TopAbs_SOLID); s.More(); s.Next()) {
            BRepClass3d_SolidClassifier inside(s.Current(), under, 1e-7);
            if (inside.State() != TopAbs_IN) continue;
            Bnd_Box piece;
            BRepBndLib::Add(s.Current(), piece, Standard_False);
            Bnd_Box room = box; // it may not go past the body and the line
            for (const auto& e : chain) for (const double h : {from, to}) { gp_Trsf t; t.SetTranslation(gp_Vec(up) * h); BRepBndLib::Add(e.Moved(TopLoc_Location(t)), room, Standard_False); }
            const gp_Pnt p0 = piece.CornerMin(), p1 = piece.CornerMax(), r0 = room.CornerMin(), r1 = room.CornerMax();
            for (int i = 1; i <= 3; ++i) if (p0.Coord(i) < r0.Coord(i) - 0.01 || p1.Coord(i) > r1.Coord(i) + 0.01) return failed(sorry);
            const gp_Vec across = gp_Vec(up).Crossed(gp_Vec(side)); // it has to end at the body and not where the slab does
            for (TopExp_Explorer v(s.Current(), TopAbs_VERTEX); v.More() && !longest; v.Next())
                for (const auto& p : {a0, b0}) if (std::abs(gp_Vec(p, BRep_Tool::Pnt(TopoDS::Vertex(v.Current()))).Dot(across)) < 1e-4) return failed(sorry);
            return combine(in, {{s.Current(), names}}, Combine::Join, step);
        }
        return failed("The line of the rib lies inside the body. Draw it where the rib should end.");
        };
        const Outcome quick = attempt(near[0], near[1]);
        return quick.ok() || (near[0] == far && near[1] == far) ? quick : attempt(far, far);
    });
}

Outcome combineBodies(const Body& in, const TopoDS_Face& target, const std::vector<TopoDS_Face>& tools, Combine how, bool keep, const std::string& step) {
    if (in.empty() || target.IsNull()) return failed("Select the target body.");
    return guarded("The bodies cannot be combined.", [&]() -> Outcome {
        const auto aim = owners(in, {target});
        auto others = owners(in, tools);
        others.erase(std::remove_if(others.begin(), others.end(), [&](const std::string& k) { return k == aim.at(0); }), others.end());
        if (others.empty()) return failed("Select another body as the tool.");
        const Body with = only(in, others);
        TopTools_IndexedMapOfShape faces;
        TopExp::MapShapes(with.shape, TopAbs_FACE, faces);
        std::vector<Solid> made;
        for (TopExp_Explorer s(with.shape, TopAbs_SOLID); s.More(); s.Next()) {
            Solid tool{s.Current(), {}};
            for (TopExp_Explorer f(s.Current(), TopAbs_FACE); f.More(); f.Next()) {
                const std::string& name = with.names[size_t(faces.FindIndex(f.Current()) - 1)];
                tool.names.set(f.Current(), keep ? step + ":" + shortened(name) : name);
            }
            made.push_back(std::move(tool));
        }
        const Body body = only(in, aim);
        const Outcome done = combine(body, made, how, step, body.shape);
        if (!done.ok()) return done;
        if (how == Combine::Join && bodyKeys(done.body).size() > others.size()) return failed("The bodies do not touch each other.");
        const Body rest = keep ? in : without(in, others);
        return {replaced(rest, owners(rest, {target}), done.body), {}};
    });
}
Outcome split(const Body& in, const std::vector<TopoDS_Face>& of, const gp_Ax3& plane, const std::string& step) {
    const char* sorry = "This body cannot be split here.";
    if (in.empty() || of.empty()) return failed("Select a body first.");
    return guarded(sorry, [&]() -> Outcome {
        const auto keys = owners(in, of), every = bodyKeys(in);
        Bnd_Box box;
        BRepBndLib::Add(in.shape, box);
        const gp_Pnt low = box.CornerMin(), high = box.CornerMax(), centre((low.XYZ() + high.XYZ()) / 2);
        const double reach = low.Distance(high) + 1;
        // A piece of the plane that is larger than everything, beside the bodies also when its origin is far away
        const gp_Pln cut(gp_Ax3(centre.Translated(gp_Vec(plane.Direction()) * -gp_Vec(plane.Location(), centre).Dot(gp_Vec(plane.Direction()))), plane.Direction(), plane.XDirection()));
        const TopoDS_Face knife = BRepBuilderAPI_MakeFace(cut, -reach, reach, -reach, reach).Face();
        TopTools_IndexedMapOfShape solids;
        TopExp::MapShapes(in.shape, TopAbs_SOLID, solids);
        TopoDS_Compound all;
        BRep_Builder builder;
        builder.MakeCompound(all);
        FaceNames names;
        bool any = false;
        for (int i = 1; i <= solids.Extent(); ++i) {
            const auto stays = [&] { builder.Add(all, solids(i)); };
            if (std::find(keys.begin(), keys.end(), every[size_t(i - 1)]) == keys.end()) { stays(); continue; }
            std::vector<TopoDS_Shape> halves; // none when the plane does not go through it
            std::vector<std::pair<TopoDS_Shape, std::string>> called;
            TopTools_ListOfShape on, with;
            on.Append(solids(i));
            with.Append(knife);
            bool above = false, below = false; // corners on both sides: then the plane goes through for sure
            for (TopExp_Explorer v(solids(i), TopAbs_VERTEX); v.More() && !(above && below); v.Next()) { const double d = gp_Vec(cut.Location(), BRep_Tool::Pnt(TopoDS::Vertex(v.Current()))).Dot(gp_Vec(plane.Direction())); above |= d > 1e-3; below |= d < -1e-3; }
            if (!surely(large(on), [&](bool cores) {
                halves.clear();
                called.clear();
                BRepAlgoAPI_Splitter op;
                op.SetArguments(on);
                op.SetTools(with);
                op.SetRunParallel(cores);
                trust(op, on, {});
                op.Build();
                if (!op.IsDone() || op.HasErrors()) return false;
                std::vector<TopoDS_Shape> pieces;
                for (TopExp_Explorer s(op.Shape(), TopAbs_SOLID); s.More(); s.Next()) pieces.push_back(s.Current());
                if (pieces.size() < 2) return !(above && below); // the kernel cannot do it, such as along the axis of a thread
                FaceNames old;
                follow(op, in, old);
                double sum = 0;
                for (const auto& p : pieces) { // the pieces share the wall between them until each one gets a copy
                    BRepBuilderAPI_Copy copy(p);
                    const TopoDS_Shape own = copy.Shape();
                    if (!sound(own)) return false;
                    sum += volumeOf(own);
                    double far = 0; // of the corner that is farthest from the plane
                    for (TopExp_Explorer v(own, TopAbs_VERTEX); v.More(); v.Next()) if (const double d = gp_Vec(cut.Location(), BRep_Tool::Pnt(TopoDS::Vertex(v.Current()))).Dot(gp_Vec(plane.Direction())); std::abs(d) > std::abs(far)) far = d;
                    const bool over = (std::abs(far) > 1e-3 ? far : gp_Vec(cut.Location(), centreOf(own)).Dot(gp_Vec(plane.Direction()))) > 0;
                    for (TopExp_Explorer f(p, TopAbs_FACE); f.More(); f.Next()) {
                        const std::string* name = old.find(f.Current());
                        called.push_back({copy.ModifiedShape(f.Current()), name ? *name : step + (over ? ":over" : ":under")});
                    }
                    halves.push_back(own);
                }
                return std::abs(sum - volumeOf(solids(i))) <= 1e-4 * sum; // the kernel measures faces between splines only about so well
            })) return failed(sorry);
            if (halves.empty()) { stays(); continue; }
            for (const auto& [f, n] : called) names.set(f, n);
            for (const auto& own : halves) builder.Add(all, own);
            any = true;
        }
        if (!any) return failed("The plane does not go through the body.");
        names.add(in);
        return {nameBody(all, names, {}, step), {}};
    });
}
Outcome thread(const Body& in, const std::vector<TopoDS_Face>& faces, const ThreadSpec& asked, const std::string& step, std::string& name) {
    const char* sorry = "This thread cannot be made here.";
    if (in.empty() || faces.empty()) return failed("Select a round face.");
    for (const auto& face : faces) {
        if (face.IsNull()) return failed("Select a round face.");
        const BRepAdaptor_Surface s(face);
        if (s.GetType() != GeomAbs_Cylinder || s.LastUParameter() - s.FirstUParameter() < 2 * kPi - 1e-6) return failed("Select a round face that goes all the way around.");
    }
    return guarded(sorry, [&]() -> Outcome {
      const auto keys = owners(in, faces);
      const Body one = only(in, keys);
      std::vector<ThreadPlace> places;
      std::unique_ptr<BRepClass3d_SolidClassifier> inside;
      std::vector<Solid> zones[2]; // taken out, and filled
      for (const auto& face : faces) {
        ThreadSpec spec = asked;
        const BRepAdaptor_Surface s(face);
        const gp_Cylinder round = s.Cylinder();
        const double radius = round.Radius(), from = s.FirstVParameter(), high = s.LastVParameter() - from;
        gp_Dir way = round.Axis().Direction();
        // Is the material outside? The axis is enough to tell, because the face goes all the way around.
        const gp_Pnt beside = s.Value(s.FirstUParameter(), from + high / 2), centre = round.Axis().Location().Translated(gp_Vec(way) * (from + high / 2));
        const gp_Vec out(centre, beside);
        if (!spec.bored) { // that takes long beside other threads, so the part is prepared only once
            if (!inside) inside = std::make_unique<BRepClass3d_SolidClassifier>(one.shape);
            inside->Perform(beside.Translated(out.Normalized() * std::min(1e-3, radius / 100)), 1e-7);
        }
        const bool hole = spec.bored || inside->State() == TopAbs_IN;
        double start = 0, length = high;
        if (spec.length > 0) {
            length = std::min(spec.length, high - spec.offset);
            start = spec.otherEnd ? high - spec.offset - length : spec.offset;
        }
        if (start < -1e-9 || length <= 0) return failed("The thread is shorter than one turn.");
        if (spec.turns > 0) spec.pitch = length / spec.turns;
        constexpr double kDeep = 0.541265877 / 0.875; // the depth for a groove of width 1, in the proportions of the standard
        ThreadSize size = threadFor(2 * radius, hole, spec.pitch, spec.fine, spec.groove * kDeep);
        if (spec.nominal > 0) size = {spec.nominal, spec.pitch > 0 ? spec.pitch : spec.fine ? finePitch(spec.nominal) : coarsePitch(spec.nominal), spec.groove * kDeep};
        const auto shown = [](double v, double to) { return std::round(v * to) / to; };
        char text[80], groove[40] = "";
        if (spec.groove > 0) std::snprintf(groove, sizeof groove, ", groove %g", shown(spec.groove, 1000));
        std::snprintf(text, sizeof text, "%s%g x %g%s%s", spec.groove > 0 ? "" : "M", shown(size.nominal, 100), shown(size.pitch, 1000), groove, spec.left ? " LH" : "");
        name = text;
        if (spec.groove > 0.96 * size.pitch) return failed("The groove is wider than the pitch. Make it narrower, or take fewer turns.");
        if (size.pitch > size.nominal * (spec.groove > 0 ? 3 : 0.4)) return failed(spec.turns > 0 ? "Too few turns for this diameter. Take more, or set the width of the groove." : "The pitch is too large for this diameter.");
        const double unit = std::min(size.pitch, size.depth() / 0.541265877), gap = hole ? spec.gap : -spec.gap, air = 0.05 * unit, hair = 0.01 * unit;
        double big = size.major() + gap, small = size.minor() + gap, flat = spec.groove > 0 ? size.pitch - spec.groove : size.pitch / 8;
        if (small <= 0.05 * big) return failed(spec.groove > 0 ? "The groove is too deep for this diameter. Make it narrower." : "The pitch is too large for this diameter.");
        // A thread stays just inside of the shaft, and a drilled hole keeps its diameter, as when it is really cut.
        // A shaft or hole of another size gets the size of the thread: it becomes thinner or thicker first.
        if (!hole && big > radius - hair && big < radius + hair) { flat += 2 * (big - radius + hair) / std::sqrt(3.); big = radius - hair; }
        if (hole && small < radius + hair && radius + hair < (small + big) / 2) small = radius + hair;
        // A hole of the nominal size or a larger one is filled up to the inner diameter first, a shaft that is too thin as well.
        const bool thicker = !hole && small - air > radius - hair, fill = thicker || (hole && !spec.bored && small < radius && big < radius + 2 * hair);
        if (hole && fill && big > radius - hair) { flat += 2 * (big - radius + hair) / std::sqrt(3.); big = radius - hair; }
        if (length < size.pitch * (1 - 1e-9)) return failed("The thread is shorter than one turn.");
        if (length / size.pitch > 200) return failed("This thread has too many turns. Take fewer, or a shorter length.");
        // The zone around the face is taken out, and a ring with the thread is put in its place.
        const double smooth = spec.bored ? radius : thicker ? std::max(small - air, radius + hair) : fill ? small : hole ? std::max(big, radius) + air : small - air, free = fill ? radius : hole ? std::min(radius, small) - air : radius + air;
        if (smooth <= 0.02 * big || free <= 0) return failed("The pitch is too large for this diameter.");
        if (spec.bored && std::abs(radius - (size.major() + air)) > 1e-7) return failed(sorry);
        const gp_Ax2 place(round.Axis().Location().Translated(gp_Vec(way) * (from + start)), way, round.XAxis().Direction());
        const auto cylinder = [&](double r) { return BRepPrimAPI_MakeCylinder(place, r, length).Shape(); };
        if (!spec.bored) zones[fill].push_back({BRepAlgoAPI_Cut(cylinder(std::max(smooth, free)), cylinder(std::min(smooth, free))).Shape(), {}});
        const double flank = (big - small) / std::sqrt(3.), root = size.pitch - flat - 2 * flank;
        const double area = kPi * ((big * big * flat + small * small * root + 2 * flank * (big * big + big * small + small * small) / 3) / size.pitch - smooth * smooth);
        places.push_back({place, big, small, flat, smooth, size.pitch, std::round(length * 1e9) / 1e9, (hole ? -area : area) * length, kPi * std::abs(smooth * smooth - radius * radius) * length * (fill ? 1 : -1), hole, fill});
      }
      const char* thin = places[0].hole ? "The wall around the hole is too thin, or something is in the way of the thread." : "The shaft is too thin inside, or something is in the way of the thread.";
      TopoDS_Compound loose;
      BRep_Builder builder;
      builder.MakeCompound(loose);
      for (const auto& f : faces) builder.Add(loose, f);
      Body body = one;
      for (const bool fill : {false, true}) if (!zones[fill].empty()) {
          Outcome notch = combine(body, std::move(zones[fill]), fill ? Combine::Join : Combine::Cut, step, loose);
          if (!notch.ok()) return failed(thin);
          body = std::move(notch.body);
      }
      double wanted = 0, most = 0;
      for (const auto& p : places) { wanted += p.taken; most += std::abs(p.taken); }
      if (std::abs(volumeOf(body.shape) - volumeOf(one.shape) - wanted) > 1e-4 * most) return failed(thin);
      const auto right = [&](const Body& b, double more, const std::vector<ThreadPlace>& at) { return !b.empty() && std::abs(grown(body, b, at) - more) < 2e-3 * std::abs(more); }; // the kernel must agree
      int made = 0;
      if (places.size() > 1) {
          double more = 0;
          for (const auto& p : places) more += p.area;
          if (Body quick = threaded(body, places, asked.left, step, made); right(quick, more, places)) return {together(without(in, keys), quick), {}};
          made = 0;
      }
      for (const auto& p : places) {
          if (!threadSides(p.big, p.small, p.flat, p.pitch, p.length, asked.left).ok()) return failed(sorry);
          if (Body quick = threaded(body, {p}, asked.left, step, made); right(quick, p.area, {p})) { body = std::move(quick); continue; }
          if (p.fill || asked.bored) return failed(sorry);
          gp_Trsf t;
          t.SetTransformation(gp_Ax3(p.at), gp_Ax3());
          const TopoDS_Shape ring = threadRing(p.big, p.small, p.flat, p.smooth, p.pitch, p.length, asked.left);
          if (!sound(ring)) return failed(sorry);
          Outcome done = combine(body, {{BRepBuilderAPI_Transform(ring, t, Standard_True).Shape(), {}}}, Combine::Join, step);
          if (!done.ok()) return done;
          if (!right(done.body, p.area, {p})) return failed(sorry);
          body = std::move(done.body);
      }
      return {together(without(in, keys), body), {}};
    });
}

} // namespace tabcad
