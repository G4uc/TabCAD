#include "Checked.h"
#include <BRepAdaptor_Surface.hxx>
#include <BRepBuilderAPI_Copy.hxx>
#include <BRepCheck_Analyzer.hxx>
#include <BRepCheck_ListOfStatus.hxx>
#include <BRepCheck_Shell.hxx>
#include <BRepCheck_Solid.hxx>
#include <BRepGProp.hxx>
#include <BRepGProp_Domain.hxx>
#include <BRepGProp_Face.hxx>
#include <BRepGProp_Vinert.hxx>
#include <BRepLib.hxx>
#include <BRep_Builder.hxx>
#include <BRep_Tool.hxx>
#include <GProp_GProps.hxx>
#include <Geom2d_Curve.hxx>
#include <OSD_Parallel.hxx>
#include <Standard_Failure.hxx>
#include <TopExp.hxx>
#include <TopExp_Explorer.hxx>
#include <TopLoc_Location.hxx>
#include <TopTools_IndexedMapOfShape.hxx>
#include <TopoDS.hxx>
#include <TopoDS_Compound.hxx>
#include <TopoDS_Edge.hxx>
#include <TopoDS_Face.hxx>
#include <TopoDS_Iterator.hxx>
#include <TopoDS_Shell.hxx>
#include <TopoDS_Solid.hxx>
#include <TopoDS_Vertex.hxx>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <list>
#include <map>
#include <mutex>
#include <numeric>
#include <set>
#include <unordered_map>
#include <vector>

namespace tabcad {
namespace {
// The tolerances of a face with all in it. An operation can raise them in the face itself, which is then looked at again.
double stampOf(const TopoDS_Face& face) {
    double sum = BRep_Tool::Tolerance(face);
    int n = 0;
    for (TopExp_Explorer e(face, TopAbs_EDGE); e.More(); e.Next()) {
        const TopoDS_Edge& edge = TopoDS::Edge(e.Current());
        sum += BRep_Tool::Tolerance(edge) * (1 + ++n % 7);
        for (TopExp_Explorer v(edge, TopAbs_VERTEX); v.More(); v.Next()) sum += BRep_Tool::Tolerance(TopoDS::Vertex(v.Current())) * (8 + n % 7);
    }
    return sum;
}

// What is known of the faces that were seen last. It holds them, so that no other face can get their address.
struct Fact { TopoDS_Face face; double stamp = 0; bool good = false, weighed = false; gp_Pnt from; double volume = 0; };
class Facts {
public:
    template <class F> void read(const std::vector<TopoDS_Face>& faces, F f) {
        const std::lock_guard<std::mutex> lock(m_lock);
        for (size_t i = 0; i < faces.size(); ++i) if (const auto k = find(faces[i]); k != m_all.end()) { m_all.splice(m_all.begin(), m_all, k); f(i, *k); }
    }
    template <class F> void write(const std::vector<TopoDS_Face>& faces, F f) {
        const std::lock_guard<std::mutex> lock(m_lock);
        for (size_t i = 0; i < faces.size(); ++i) {
            auto k = find(faces[i]);
            if (k == m_all.end()) { m_all.push_front({}); k = m_all.begin(); k->face = faces[i]; m_at.emplace(faces[i].TShape().get(), k); }
            f(i, *k);
        }
        while (m_all.size() > kMost) {
            const auto last = std::prev(m_all.end());
            const auto [a, b] = m_at.equal_range(last->face.TShape().get());
            for (auto k = a; k != b; ++k) if (k->second == last) { m_at.erase(k); break; }
            m_all.erase(last);
        }
    }
private:
    static constexpr size_t kMost = 6000;
    using At = std::list<Fact>::iterator;
    At find(const TopoDS_Face& face) {
        const auto [a, b] = m_at.equal_range(face.TShape().get());
        for (auto k = a; k != b; ++k) if (k->second->face.IsEqual(face)) return k->second;
        return m_all.end();
    }
    std::mutex m_lock;
    std::list<Fact> m_all; // the last used one is the first
    std::unordered_multimap<const void*, At> m_at;
};
Facts& facts() { static Facts f; return f; }

std::vector<TopoDS_Face> facesOf(const TopoDS_Shape& shape) {
    std::vector<TopoDS_Face> faces;
    for (TopExp_Explorer f(shape, TopAbs_FACE); f.More(); f.Next()) faces.push_back(TopoDS::Face(f.Current()));
    return faces;
}
int outlines(const TopoDS_Face& face) {
    int n = 0;
    for (TopoDS_Iterator w(face); w.More(); w.Next()) ++n;
    return n;
}
// The kernel works out the lines on a flat face again and again unless the edges have them. Only a copy gets them.
TopoDS_Face prepared(const TopoDS_Face& face) {
    if (outlines(face) < 4 || BRepAdaptor_Surface(face, Standard_False).GetType() != GeomAbs_Plane) return face;
    const TopoDS_Face copy = TopoDS::Face(BRepBuilderAPI_Copy(face, Standard_False).Shape());
    for (TopExp_Explorer e(copy, TopAbs_EDGE); e.More(); e.Next()) BRepLib::BuildPCurveForEdgeOnPlane(TopoDS::Edge(e.Current()), copy);
    return copy;
}
bool fine(const BRepCheck_ListOfStatus& all) {
    for (const auto s : all) if (s != BRepCheck_NoError) return false;
    return true;
}
// How the faces of a solid hang together, without a look into them: is every shell closed, turned the right way, and where it belongs?
bool holdsTogether(const TopoDS_Shape& shape) {
    TopTools_IndexedMapOfShape solids;
    TopExp::MapShapes(shape, TopAbs_SOLID, solids);
    for (int i = 1; i <= solids.Extent(); ++i) {
        const Handle(BRepCheck_Solid) solid = new BRepCheck_Solid(TopoDS::Solid(solids(i)));
        if (!fine(solid->Status())) return false;
        for (TopoDS_Iterator s(solids(i)); s.More(); s.Next()) {
            if (s.Value().ShapeType() != TopAbs_SHELL) return false;
            const Handle(BRepCheck_Shell) shell = new BRepCheck_Shell(TopoDS::Shell(s.Value()));
            shell->InContext(solids(i));
            if (!fine(shell->Status())) return false;
            for (shell->InitContextIterator(); shell->MoreShapeInContext(); shell->NextShapeInContext()) if (!fine(shell->StatusOnShape())) return false;
        }
    }
    return true;
}
constexpr size_t kFew = 7; // so few faces are done at once
} // namespace

FlatLines::FlatLines(const TopoDS_Shape& shape) {
    TopTools_IndexedMapOfShape faces;
    TopExp::MapShapes(shape, TopAbs_FACE, faces);
    for (int i = 1; i <= faces.Extent(); ++i) {
        const TopoDS_Face& face = TopoDS::Face(faces(i));
        if (outlines(face) < 4 || BRepAdaptor_Surface(face, Standard_False).GetType() != GeomAbs_Plane) continue;
        for (TopExp_Explorer e(face, TopAbs_EDGE); e.More(); e.Next()) {
            const TopoDS_Edge& edge = TopoDS::Edge(e.Current());
            Handle(Geom2d_Curve) line;
            Standard_Boolean missing = Standard_False;
            BRepLib::BuildPCurveForEdgeOnPlane(edge, face, line, missing);
            if (!missing || line.IsNull()) continue;
            BRep_Builder().UpdateEdge(edge, line, face, 0);
            m_made.push_back({edge, face});
        }
    }
}
FlatLines::~FlatLines() { for (const auto& [edge, face] : m_made) BRep_Builder().UpdateEdge(edge, Handle(Geom2d_Curve)(), face, 0); }

double volumeOf(const TopoDS_Shape& shape) {
    if (shape.IsNull()) return 0;
    const auto faces = facesOf(shape);
    TopTools_IndexedMapOfShape corners;
    if (faces.size() > kFew) TopExp::MapShapes(shape, TopAbs_VERTEX, corners);
    if (corners.Extent()) { // the same as below, on all cores: what every face adds, seen from one point
        gp_XYZ low(1e300, 1e300, 1e300), high(-1e300, -1e300, -1e300);
        for (int i = 1; i <= corners.Extent(); ++i) {
            const gp_Pnt p = BRep_Tool::Pnt(TopoDS::Vertex(corners(i)));
            for (int k = 1; k <= 3; ++k) { low.SetCoord(k, std::min(low.Coord(k), p.Coord(k))); high.SetCoord(k, std::max(high.Coord(k), p.Coord(k))); }
        }
        // The point is near the middle, but on a coarse grid: it stays where it is while the shape changes a little.
        const double grid = std::exp2(std::ceil(std::log2(std::max({high.X() - low.X(), high.Y() - low.Y(), high.Z() - low.Z(), 1e-3}))));
        gp_Pnt from;
        for (int k = 1; k <= 3; ++k) from.SetCoord(k, std::round((low.Coord(k) + high.Coord(k)) / 2 / grid) * grid);
        std::vector<double> parts(faces.size());
        std::vector<char> known(faces.size());
        facts().read(faces, [&](size_t i, const Fact& f) { if (f.weighed && f.from.IsEqual(from, 0)) { parts[i] = f.volume; known[i] = 1; } });
        // What a face adds is linear in the point. So one that is there many times, as the threads of equal holes, is measured from four points only.
        struct Look { int face; TopoDS_Face of; gp_Pnt from; double sum = 0; };
        struct Many { std::vector<int> faces; size_t look; };
        std::vector<Look> looks;
        std::vector<Many> many;
        std::map<std::pair<const void*, int>, std::vector<int>> equal;
        for (size_t i = 0; i < faces.size(); ++i) if (!known[i]) equal[{faces[i].TShape().get(), int(faces[i].Orientation())}].push_back(int(i));
        const auto inside = [&](int i) { return from.Transformed(faces[size_t(i)].Location().Transformation().Inverted()); };
        for (auto& [key, all] : equal) {
            if (all.size() < 6) { for (int i : all) looks.push_back({i, faces[size_t(i)], from}); continue; }
            const TopoDS_Face own = TopoDS::Face(faces[size_t(all[0])].Located(TopLoc_Location()));
            const gp_Pnt p = inside(all[0]);
            many.push_back({all, looks.size()});
            for (const gp_Vec& by : {gp_Vec(), gp_Vec(grid, 0, 0), gp_Vec(0, grid, 0), gp_Vec(0, 0, grid)}) looks.push_back({-1, own, p.Translated(by)});
        }
        std::atomic<bool> bad{false};
        OSD_Parallel::For(0, int(looks.size()), [&](int k) {
            Look& l = looks[size_t(k)];
            const TopoDS_Face& face = l.of;
            if (face.Orientation() != TopAbs_FORWARD && face.Orientation() != TopAbs_REVERSED) return;
            if (!TopExp_Explorer(face, TopAbs_WIRE).More()) { bad = true; return; }
            try {
                BRepGProp_Face on(face);
                BRepGProp_Domain borders(face);
                l.sum = BRepGProp_Vinert(on, borders, l.from).Mass();
            } catch (const Standard_Failure&) { bad = true; }
        }, looks.size() < 3);
        for (const auto& l : looks) if (l.face >= 0) parts[size_t(l.face)] = l.sum;
        for (const auto& m : many) for (int i : m.faces) {
            const Look* l = &looks[m.look];
            const gp_Vec by(l[0].from, inside(i));
            parts[size_t(i)] = l[0].sum + ((l[1].sum - l[0].sum) * by.X() + (l[2].sum - l[0].sum) * by.Y() + (l[3].sum - l[0].sum) * by.Z()) / grid;
        }
        if (!bad) {
            if (!looks.empty()) facts().write(faces, [&](size_t i, Fact& f) { f.weighed = true; f.from = from; f.volume = parts[i]; });
            return std::accumulate(parts.begin(), parts.end(), 0.);
        }
    }
    GProp_GProps p;
    BRepGProp::VolumeProperties(shape, p);
    return p.Mass();
}

bool wellFormed(const TopoDS_Shape& shape) {
    if (shape.IsNull()) return false;
    const auto faces = facesOf(shape);
    if (faces.size() <= kFew || TopExp_Explorer(shape, TopAbs_FACE, TopAbs_SOLID).More() || TopExp_Explorer(shape, TopAbs_EDGE, TopAbs_FACE).More()) return BRepCheck_Analyzer(shape, Standard_True, Standard_False).IsValid();
    std::vector<double> stamps(faces.size());
    for (size_t i = 0; i < faces.size(); ++i) stamps[i] = stampOf(faces[i]);
    std::vector<char> known(faces.size());
    size_t old = 0;
    // How the faces hang together, and what is in the new ones; the geometry is a matter of single faces.
    facts().read(faces, [&](size_t i, const Fact& f) { if (f.good && f.stamp == stamps[i]) { known[i] = 1; ++old; } });
    if (!holdsTogether(shape)) return false;
    TopoDS_Compound rest;
    BRep_Builder builder;
    builder.MakeCompound(rest);
    std::set<const void*> seen; // the same face at another place is as good
    for (size_t i = 0; i < faces.size(); ++i) if (!known[i] && seen.insert(faces[i].TShape().get()).second) builder.Add(rest, prepared(faces[i]));
    if (old < faces.size() && !BRepCheck_Analyzer(rest, Standard_True, Standard_True).IsValid()) return false;
    if (old < faces.size()) facts().write(faces, [&](size_t i, Fact& f) { f.good = true; f.stamp = stamps[i]; });
    return true;
}
} // namespace tabcad
