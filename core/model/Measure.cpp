#include "Measure.h"
#include "Body.h"
#include <BRepAdaptor_Curve.hxx>
#include <BRepAdaptor_Surface.hxx>
#include <BRepClass_FaceClassifier.hxx>
#include <BRepExtrema_DistShapeShape.hxx>
#include <BRepGProp.hxx>
#include <BRepTools.hxx>
#include <BRep_Tool.hxx>
#include <ElCLib.hxx>
#include <GCPnts_AbscissaPoint.hxx>
#include <GProp_GProps.hxx>
#include <Standard_Failure.hxx>
#include <TopExp.hxx>
#include <TopExp_Explorer.hxx>
#include <TopoDS.hxx>
#include <TopoDS_Vertex.hxx>
#include <TopoDS_Wire.hxx>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <gp_Circ.hxx>
#include <gp_Cone.hxx>
#include <gp_Cylinder.hxx>
#include <gp_Lin.hxx>
#include <gp_Pln.hxx>
#include <gp_Sphere.hxx>
#include <gp_Torus.hxx>
#include <numeric>
#include <optional>

namespace tabcad {
namespace {
constexpr double kDegrees = 180 / 3.14159265358979323846;

std::string text(double v, const char* unit) {
    char b[64];
    std::snprintf(b, sizeof b, "%.3f", std::abs(v) < 5e-4 ? 0. : v);
    std::string s = b;
    s.erase(s.find_last_not_of('0') + 1);
    if (s.back() == '.') s.pop_back();
    return s + unit;
}
std::string mm(double v) { return text(v, " mm"); }

double lengthOf(const TopoDS_Edge& e) {
    const BRepAdaptor_Curve c(e);
    return GCPnts_AbscissaPoint::Length(c, 1e-6);
}
bool endless(const TopoDS_Shape& s) {
    if (s.ShapeType() == TopAbs_EDGE) { const BRepAdaptor_Curve c(TopoDS::Edge(s)); return c.GetType() == GeomAbs_Line && c.LastParameter() - c.FirstParameter() > 1.9 * kEndless; }
    if (s.ShapeType() != TopAbs_FACE) return false;
    const BRepAdaptor_Surface f(TopoDS::Face(s));
    return f.GetType() == GeomAbs_Plane && f.LastUParameter() - f.FirstUParameter() > 1.9 * kEndless;
}
double areaOf(const TopoDS_Face& f) {
    GProp_GProps p;
    BRepGProp::SurfaceProperties(f, p);
    return std::abs(p.Mass());
}
double outlineOf(const TopoDS_Face& f) {
    double sum = 0;
    for (TopExp_Explorer e(f, TopAbs_EDGE); e.More(); e.Next())
        if (const auto& edge = TopoDS::Edge(e.Current()); !BRep_Tool::Degenerated(edge) && !BRep_Tool::IsClosed(edge, f)) sum += lengthOf(edge);
    return sum;
}

// What an item has in common with others of its kind
struct Traits {
    std::optional<gp_Lin> line;  // a straight edge
    std::optional<gp_Pln> plane; // a flat face
    std::optional<gp_Lin> axis;  // of a round face or edge, through its centre
    std::optional<gp_Pnt> point;
    bool round = false;          // a circle or arc: `axis` starts at its centre
};
Traits look(const TopoDS_Shape& s) {
    Traits t;
    if (s.ShapeType() == TopAbs_VERTEX) t.point = BRep_Tool::Pnt(TopoDS::Vertex(s));
    else if (s.ShapeType() == TopAbs_EDGE) {
        const BRepAdaptor_Curve c(TopoDS::Edge(s));
        if (c.GetType() == GeomAbs_Line) t.line = endless(s) ? c.Line() : gp_Lin(c.Value(c.FirstParameter()), c.Line().Direction());
        if (c.GetType() == GeomAbs_Circle) { t.axis = gp_Lin(c.Circle().Location(), c.Circle().Axis().Direction()); t.round = true; }
    } else {
        const BRepAdaptor_Surface f(TopoDS::Face(s));
        if (f.GetType() == GeomAbs_Plane) t.plane = f.Plane();
        if (f.GetType() == GeomAbs_Cylinder) t.axis = gp_Lin(f.Cylinder().Axis());
        if (f.GetType() == GeomAbs_Cone) t.axis = gp_Lin(f.Cone().Axis());
        if (f.GetType() == GeomAbs_Torus) t.axis = gp_Lin(f.Torus().Axis());
    }
    return t;
}

// The circle that is the whole outline, if there is one
std::optional<gp_Circ> roundBy(const TopoDS_Wire& w) {
    std::optional<gp_Circ> all;
    double angle = 0;
    for (TopExp_Explorer e(w, TopAbs_EDGE); e.More(); e.Next()) {
        const BRepAdaptor_Curve c(TopoDS::Edge(e.Current()));
        if (c.GetType() != GeomAbs_Circle) return {};
        if (all && (all->Location().Distance(c.Circle().Location()) > 1e-6 || std::abs(all->Radius() - c.Circle().Radius()) > 1e-6)) return {};
        all = c.Circle();
        angle += c.LastParameter() - c.FirstParameter();
    }
    return std::abs(angle * kDegrees - 360) < 1e-6 ? all : std::nullopt;
}

// The size of a round item over its middle: the diameter when it goes all the way around, else the radius
void across(const gp_Pnt& centre, const gp_Vec& way, double radius, bool whole, Measured& out) {
    if (way.Magnitude() < 1e-9) return;
    const gp_Vec to = way.Normalized() * radius;
    if (whole) out.sizes.push_back({centre.Translated(-to), centre.Translated(to), "\xC3\x98 " + mm(2 * radius)});
    else out.sizes.push_back({centre, centre.Translated(to), "R " + mm(radius)});
}
// The angle in a corner between two arms, to be drawn as an arc
Measured::Line corner(const gp_Pnt& p, const gp_Vec& u, const gp_Vec& v, double turn, double reach) {
    const gp_Vec from = u.Normalized();
    gp_Vec side = v - from * v.Dot(from);
    if (side.Magnitude() < 1e-9 * v.Magnitude()) return {p, p, text(turn * kDegrees, "°")}; // straight on: no plane to draw it in
    return {p, p, text(turn * kDegrees, "°"), from, side.Normalized(), turn, reach};
}
void describe(const TopoDS_Shape& s, const std::string& number, Measured& out) {
    const auto title = [&](const char* kind) { out.rows.push_back({number + kind, ""}); };
    if (s.ShapeType() == TopAbs_VERTEX) {
        const gp_Pnt p = BRep_Tool::Pnt(TopoDS::Vertex(s));
        title("Point");
        out.rows.insert(out.rows.end(), {{"X", mm(p.X())}, {"Y", mm(p.Y())}, {"Z", mm(p.Z())}});
        return;
    }
    if (s.ShapeType() == TopAbs_EDGE) {
        const BRepAdaptor_Curve c(TopoDS::Edge(s));
        if (endless(s)) return title("Axis");
        const double angle = (c.LastParameter() - c.FirstParameter()) * kDegrees;
        const bool circle = c.GetType() == GeomAbs_Circle, whole = circle && angle > 360 - 1e-6;
        title(c.GetType() == GeomAbs_Line ? "Straight edge" : whole ? "Circle" : circle ? "Arc" : "Edge");
        out.rows.push_back({"Length", mm(lengthOf(TopoDS::Edge(s)))});
        if (circle) out.rows.insert(out.rows.end(), {{"Diameter", mm(2 * c.Circle().Radius())}, {"Radius", mm(c.Circle().Radius())}});
        if (circle && !whole) out.rows.push_back({"Angle", text(angle, "°")});
        const double u = c.FirstParameter(), v = c.LastParameter();
        const gp_Pnt half = c.Value((u + v) / 2);
        if (circle && !whole) { // its radius stays clear of the value of the angle
            const gp_Pnt at = c.Circle().Location();
            across(at, gp_Vec(at, c.Value(u + (v - u) * 0.65)), c.Circle().Radius(), false, out);
            out.sizes.push_back(corner(at, gp_Vec(at, c.Value(u)), gp_Vec(at, c.Value(u + std::min(v - u, 1.) / 2)), v - u, c.Circle().Radius()));
        } else if (circle) across(c.Circle().Location(), gp_Vec(c.Circle().Location(), half), c.Circle().Radius(), whole, out);
        else if (c.GetType() == GeomAbs_Line) out.sizes.push_back({c.Value(u), c.Value(v), mm(lengthOf(TopoDS::Edge(s)))});
        else out.sizes.push_back({half, half, mm(lengthOf(TopoDS::Edge(s)))});
        return;
    }
    const TopoDS_Face face = TopoDS::Face(s);
    const BRepAdaptor_Surface f(face);
    const auto kind = f.GetType();
    if (endless(s)) return title("Plane");
    if (kind == GeomAbs_Plane) {
        const TopoDS_Wire outline = BRepTools::OuterWire(face);
        if (const auto round = outline.IsNull() ? std::nullopt : roundBy(outline)) {
            std::vector<TopoDS_Wire> holes;
            for (TopExp_Explorer w(face, TopAbs_WIRE); w.More(); w.Next()) if (!w.Current().IsSame(outline)) holes.push_back(TopoDS::Wire(w.Current()));
            const auto hole = holes.size() == 1 ? roundBy(holes[0]) : std::nullopt;
            const bool ring = hole && hole->Location().Distance(round->Location()) < 1e-6;
            title(ring ? "Ring" : "Circle");
            out.rows.insert(out.rows.end(), {{"Area", text(areaOf(face), " mm²")}, {"Radius", mm(round->Radius())}, {"Diameter", mm(2 * round->Radius())}});
            if (ring) out.rows.insert(out.rows.end(), {{"Inner radius", mm(hole->Radius())}, {"Inner diameter", mm(2 * hole->Radius())}});
            across(round->Location(), gp_Vec(round->XAxis().Direction()), round->Radius(), true, out);
            if (ring) across(hole->Location(), gp_Vec(round->YAxis().Direction()), hole->Radius(), true, out);
            return;
        }
    }
    title(kind == GeomAbs_Plane ? "Flat face" : kind == GeomAbs_Cylinder ? "Round face" : kind == GeomAbs_Cone ? "Conical face" : kind == GeomAbs_Sphere ? "Spherical face" : "Face");
    out.rows.insert(out.rows.end(), {{"Area", text(areaOf(face), " mm²")}, {"Perimeter", mm(outlineOf(face))}});
    const double r = kind == GeomAbs_Cylinder ? f.Cylinder().Radius() : kind == GeomAbs_Sphere ? f.Sphere().Radius() : kind == GeomAbs_Torus ? f.Torus().MinorRadius() : 0;
    if (r > 0 && kind != GeomAbs_Torus) out.rows.push_back({"Diameter", mm(2 * r)});
    if (r > 0) out.rows.push_back({"Radius", mm(r)});
    if (kind == GeomAbs_Cylinder || kind == GeomAbs_Sphere) {
        const double u = (f.FirstUParameter() + f.LastUParameter()) / 2, v = (f.FirstVParameter() + f.LastVParameter()) / 2;
        const gp_Pnt on = f.Value(u, v), centre = kind == GeomAbs_Sphere ? f.Sphere().Location() : f.Cylinder().Location().Translated(gp_Vec(f.Cylinder().Axis().Direction()) * gp_Vec(f.Cylinder().Location(), on).Dot(gp_Vec(f.Cylinder().Axis().Direction())));
        across(centre, gp_Vec(centre, on), r, f.LastUParameter() - f.FirstUParameter() > 360 / kDegrees - 1e-6, out);
    }
    if (kind == GeomAbs_Cone) out.rows.push_back({"Cone angle", text(2 * std::abs(f.Cone().SemiAngle()) * kDegrees, "°")});
}

// Flat faces that look at each other are as far apart as their planes, as soon as one point of the one is over the other.
// The kernel would compare every edge with every other one, because all of them are equally near.
bool facing(const TopoDS_Shape& a, const TopoDS_Shape& b, const Traits& s, const Traits& t, gp_Pnt& p, gp_Pnt& q) {
    if (!s.plane || !t.plane || endless(a) || endless(b) || !s.plane->Axis().Direction().IsParallel(t.plane->Axis().Direction(), 1e-9)) return false;
    const auto down = [](const gp_Pln& l, const gp_Pnt& x) { return x.Translated(gp_Vec(l.Axis().Direction()) * -gp_Vec(l.Location(), x).Dot(gp_Vec(l.Axis().Direction()))); };
    const auto points = [](const TopoDS_Face& f) {
        std::vector<gp_Pnt> all{middle(f)};
        for (TopExp_Explorer e(f, TopAbs_EDGE); e.More() && all.size() < 40; e.Next()) if (const auto& edge = TopoDS::Edge(e.Current()); !BRep_Tool::Degenerated(edge)) all.push_back(middle(edge));
        return all;
    };
    const TopoDS_Face &f = TopoDS::Face(a), &g = TopoDS::Face(b);
    for (const auto& x : points(f)) { p = x; q = down(*t.plane, x); if (p.Distance(q) < 1e-6) return false; if (BRepClass_FaceClassifier(g, q, 1e-7).State() == TopAbs_IN) return true; }
    for (const auto& x : points(g)) { q = x; p = down(*s.plane, x); if (BRepClass_FaceClassifier(f, p, 1e-7).State() == TopAbs_IN) return true; }
    return false;
}

void between(const TopoDS_Shape& a, const TopoDS_Shape& b, Measured& out) {
    const Traits s = look(a), t = look(b);
    out.rows.push_back({"Between them", ""});
    const auto foot = [](const gp_Lin& l, const gp_Pnt& p) { return l.Location().Translated(gp_Vec(l.Direction()) * gp_Vec(l.Location(), p).Dot(gp_Vec(l.Direction()))); };
    const auto down = [](const gp_Pln& l, const gp_Pnt& p) { return p.Translated(gp_Vec(l.Axis().Direction()) * -gp_Vec(l.Location(), p).Dot(gp_Vec(l.Axis().Direction()))); };
    double distance = -1;
    gp_Pnt p, q, first;
    // The same way in steps along the axes, in the rows and on the part
    const auto along = [&](const gp_Pnt& p, const gp_Pnt& q) {
        const gp_Vec d(p, q);
        const double way[] = {d.X(), d.Y(), d.Z()};
        if (std::max({std::abs(way[0]), std::abs(way[1]), std::abs(way[2])}) > d.Magnitude() - 1e-6) return; // it runs along an axis
        out.rows.insert(out.rows.end(), {{"Along X", mm(std::abs(way[0]))}, {"Along Y", mm(std::abs(way[1]))}, {"Along Z", mm(std::abs(way[2]))}});
        gp_Pnt from = p;
        for (int k = 0; k < 3; ++k) if (std::abs(way[k]) > 5e-4) {
            gp_Pnt to = from;
            to.SetCoord(k + 1, q.Coord(k + 1));
            out.ways.push_back({from, to, std::string(1, "XYZ"[k]) + " " + mm(std::abs(way[k]))});
            from = to;
        }
    };
    // For two holes the way from center to center counts, not the one between their edges
    gp_Pnt from, to;
    bool centers = false;
    if (s.axis && t.axis && ((s.round && t.round) || s.axis->Direction().IsParallel(t.axis->Direction(), 1e-7))) {
        from = s.axis->Location();
        to = s.round && t.round ? t.axis->Location() : foot(*t.axis, from);
        centers = from.Distance(to) > 1e-6;
    }
    if (facing(a, b, s, t, p, q)) distance = p.Distance(q);
    else if (const BRepExtrema_DistShapeShape gap(a, b); gap.IsDone() && gap.NbSolution() > 0) { p = gap.PointOnShape1(1); q = gap.PointOnShape2(1); distance = gap.Value(); }
    first = p;
    if (distance >= 0) {
        if (endless(a) && endless(b) && distance > 1e-6) { // parallel, or lines that pass each other: show it where the part is
            if (s.plane && t.plane) { p = s.plane->Location(); q = down(*t.plane, p); }
            else if (s.plane || t.plane) { const auto &l = s.plane ? t : s; const gp_Pnt on = l.line->Location(); p = on; q = down(s.plane ? *s.plane : *t.plane, on); }
            else if (s.line->Direction().IsParallel(t.line->Direction(), 1e-7)) { p = s.line->Location(); q = foot(*t.line, p); }
        }
        out.rows.push_back({"Distance", mm(distance)});
        if (distance > 1e-6) {
            out.lines.push_back({p, q, mm(distance)});
            if (!centers) along(p, q);
        }
    }
    const auto other = [&](const char* label, double v, const gp_Pnt& p, const gp_Pnt& q) {
        if (std::abs(v - distance) < 1e-6) return;
        out.rows.push_back({label, mm(v)});
        if (v > 1e-6) out.lines.push_back({p, q, mm(v)});
    };
    const double tiny = 1e-7;
    // At a right angle to the plane or line of an item, also where that goes on beyond the item
    const auto upright = [&](const gp_Pnt& p, const gp_Pnt& q) {
        const double v = p.Distance(q);
        out.rows.push_back({"Perpendicular distance", mm(v)});
        if (v > 1e-6 && std::abs(v - distance) > 1e-6) out.lines.push_back({p, q, mm(v)});
    };
    if (s.point || t.point) {
        const Traits &dot = s.point ? s : t, &with = s.point ? t : s;
        if (with.plane) upright(*dot.point, down(*with.plane, *dot.point));
        if (with.line) upright(*dot.point, foot(*with.line, *dot.point));
    } else if (s.line && t.line) {
        const gp_Vec u(s.line->Direction()), v(t.line->Direction()), n = u.Crossed(v), gap(s.line->Location(), t.line->Location());
        if (s.line->Direction().IsParallel(t.line->Direction(), tiny)) { const gp_Pnt p = distance >= 0 && !endless(a) ? first : s.line->Location(); upright(p, foot(*t.line, p)); }
        else if (n.Magnitude() > tiny && std::abs(gap.Dot(n.Normalized())) > 1e-6) { // they pass each other
            const gp_Pnt p = s.line->Location().Translated(u * (gap.Crossed(v).Dot(n) / n.SquareMagnitude()));
            upright(p, foot(*t.line, p));
        }
    } else if ((s.line && t.plane) || (s.plane && t.line)) {
        const gp_Lin& line = s.line ? *s.line : *t.line;
        const gp_Pln& plane = s.plane ? *s.plane : *t.plane;
        if (line.Direction().IsNormal(plane.Axis().Direction(), tiny)) upright(line.Location(), down(plane, line.Location()));
    }
    if (s.plane && t.plane && s.plane->Axis().Direction().IsParallel(t.plane->Axis().Direction(), tiny)) {
        const gp_Pnt p = distance >= 0 ? first : s.plane->Location(), q = down(*t.plane, p);
        other("Between planes", p.Distance(q), p, q);
    }
    if (s.axis && t.axis) {
        const gp_Pnt p = s.axis->Location(), q = t.axis->Location();
        if (s.round && t.round) other("Between centers", p.Distance(q), p, q);
        else if (s.axis->Direction().IsParallel(t.axis->Direction(), tiny)) other("Between axes", p.Distance(foot(*t.axis, p)), p, foot(*t.axis, p));
        if (centers) along(from, to);
    } else if (s.axis || t.axis) {
        const Traits &round = s.axis ? s : t, &with = s.axis ? t : s;
        const gp_Pnt c = round.axis->Location();
        const char* label = round.round ? "From the center" : "From the axis";
        if (with.point) { const gp_Pnt q = round.round ? c : foot(*round.axis, *with.point); other(label, with.point->Distance(q), *with.point, q); }
        if (with.line && (round.round || with.line->Direction().IsParallel(round.axis->Direction(), tiny))) other(label, c.Distance(foot(*with.line, c)), c, foot(*with.line, c));
        if (with.plane && (round.round || with.plane->Axis().Direction().IsNormal(round.axis->Direction(), tiny))) other(label, c.Distance(down(*with.plane, c)), c, down(*with.plane, c));
    }
    // Angles: a flat face counts by its normal, everything round by its axis
    const auto way = [](const Traits& x) -> std::optional<gp_Dir> { if (x.line) return x.line->Direction(); if (x.plane) return x.plane->Axis().Direction(); if (x.axis && !x.round) return x.axis->Direction(); return {}; };
    if (const auto u = way(s), v = way(t); u && v) {
        double angle = u->Angle(*v) * kDegrees;
        if (angle > 90) angle = 180 - angle;
        if (bool(s.plane) != bool(t.plane)) angle = 90 - angle;
        const bool plain = angle < 5e-4 || angle > 90 - 5e-4;
        out.rows.push_back({"Angle", text(angle, "°") + (plain ? "" : " / " + text(180 - angle, "°"))});
        if (angle > 5e-4 && distance >= 0 && !endless(a) && !endless(b)) {
            gp_Pnt at = first;
            if (s.plane && t.plane) { // faces that meet: in the middle of their edge
                TopTools_IndexedMapOfShape edges;
                TopExp::MapShapes(a, TopAbs_EDGE, edges);
                for (TopExp_Explorer e(b, TopAbs_EDGE); e.More(); e.Next()) if (edges.Contains(e.Current())) { at = middle(TopoDS::Edge(e.Current())); break; }
            }
            const auto inside = [&](const TopoDS_Shape& x) { return x.ShapeType() == TopAbs_FACE ? middle(TopoDS::Face(x)) : middle(TopoDS::Edge(x)); };
            const auto towards = [&](gp_Vec w, const TopoDS_Shape& x) { return w.Dot(gp_Vec(at, inside(x))) < 0 ? -w : w; };
            const auto size = [&](const TopoDS_Shape& x) { return x.ShapeType() == TopAbs_FACE ? std::sqrt(areaOf(TopoDS::Face(x))) : lengthOf(TopoDS::Edge(x)); };
            gp_Vec one(*u), two(*v);
            if (s.plane && t.plane) { const gp_Vec along = one.Crossed(two); one = one.Crossed(along); two = two.Crossed(along); }
            else if (s.plane || t.plane) { // a line and the way under it in the plane
                gp_Vec &line = s.plane ? two : one, &flat = s.plane ? one : two;
                const gp_Vec normal = flat;
                line = towards(line, s.plane ? b : a);
                flat = line - normal * line.Dot(normal);
                if (flat.Magnitude() < 1e-6) { flat = gp_Vec(at, inside(s.plane ? a : b)); flat -= normal * flat.Dot(normal); }
            }
            if (bool(s.plane) == bool(t.plane)) {
                one = towards(one, a);
                two = towards(two, b);
                if (distance > 1e-6 && one.Angle(two) * kDegrees > 90) two = -two; // they do not meet: the smaller angle
            }
            if (one.Magnitude() > 1e-9 && two.Magnitude() > 1e-9) out.sizes.push_back(corner(at, one, two, one.Angle(two), std::min(size(a), size(b))));
            else out.sizes.push_back({at, at, text(angle, "°")});
        }
    }
}
} // namespace

Measured measure(const std::vector<TopoDS_Shape>& items) {
    Measured out;
    try {
        if (items.size() > 2) {
            double length = 0, area = 0;
            int edges = 0, faces = 0;
            for (const auto& s : items) {
                if (endless(s)) continue;
                if (s.ShapeType() == TopAbs_EDGE) { length += lengthOf(TopoDS::Edge(s)); ++edges; }
                if (s.ShapeType() == TopAbs_FACE) { area += areaOf(TopoDS::Face(s)); ++faces; }
            }
            out.rows.push_back({std::to_string(items.size()) + " items", ""});
            if (edges) out.rows.push_back({edges == 1 ? "Length" : "Total length", mm(length)});
            if (faces) out.rows.push_back({faces == 1 ? "Area" : "Total area", text(area, " mm²")});
            return out;
        }
        for (size_t i = 0; i < items.size(); ++i) describe(items[i], items.size() > 1 ? std::to_string(i + 1) + ": " : "", out);
        if (items.size() > 1) out.sizes.clear(); // on the part only what is between them, or it would be too much
        if (items.size() == 2) between(items[0], items[1], out);
    } catch (const Standard_Failure&) {
        out.rows.push_back({"This cannot be measured.", ""});
    }
    return out;
}

// Among more than two items: how far parallel edges, arcs around one centre and parallel faces are from the nearest one of their kind
static void gaps(const std::vector<TopoDS_Shape>& items, Measured& out) {
    constexpr size_t kMost = 12; // more of them would only hide the part
    struct Gap { double size; size_t a, b; gp_Pnt p, q; };
    std::vector<Gap> all;
    std::vector<Traits> kinds;
    for (const auto& s : items) kinds.push_back(endless(s) ? Traits{} : look(s));
    for (size_t i = 0; i < items.size(); ++i) for (size_t k = 0; k < i; ++k) {
        const Traits &s = kinds[k], &t = kinds[i];
        gp_Pnt p, q;
        if (s.line && t.line) {
            if (!s.line->Direction().IsParallel(t.line->Direction(), 1e-6)) continue;
            const gp_Pnt start = s.line->Location();
            const gp_Vec way(s.line->Direction());
            const BRepAdaptor_Curve a(TopoDS::Edge(items[k])), b(TopoDS::Edge(items[i]));
            const auto on = [&](const gp_Pnt& x) { return gp_Vec(start, x).Dot(way); };
            const auto [a0, a1] = std::minmax({on(a.Value(a.FirstParameter())), on(a.Value(a.LastParameter()))});
            const auto [b0, b1] = std::minmax({on(b.Value(b.FirstParameter())), on(b.Value(b.LastParameter()))});
            const double from = std::max(a0, b0), to = std::min(a1, b1);
            if (to - from < 1e-6) continue; // they do not lie beside each other
            p = start.Translated(way * (from + (to - from) * 0.3)); // clear of their lengths in the middle
            q = t.line->Location().Translated(way * gp_Vec(t.line->Location(), p).Dot(way));
        } else if (s.round && t.round) {
            const gp_Circ a = BRepAdaptor_Curve(TopoDS::Edge(items[k])).Circle(), b = BRepAdaptor_Curve(TopoDS::Edge(items[i])).Circle();
            if (a.Location().Distance(b.Location()) > 1e-6 || !a.Axis().Direction().IsParallel(b.Axis().Direction(), 1e-6) || std::abs(a.Radius() - b.Radius()) < 1e-6) continue;
            const BRepAdaptor_Curve c(TopoDS::Edge(items[k])), d(TopoDS::Edge(items[i]));
            bool found = false;
            for (double f : {0.5, 0.2, 0.8, 0.05, 0.95}) { // a place where both of them are
                p = c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * f);
                q = b.Location().Translated(gp_Vec(b.Location(), p).Normalized() * b.Radius());
                double u = ElCLib::Parameter(b, q);
                while (u < d.FirstParameter() - 1e-9) u += 2 * M_PI;
                if ((found = u <= d.LastParameter() + 1e-9)) break;
            }
            if (!found) continue;
        } else if (!(s.plane && t.plane && items.size() <= 20 && facing(items[k], items[i], s, t, p, q))) continue;
        if (const double size = p.Distance(q); size > 1e-6) all.push_back({size, k, i, p, q});
    }
    std::stable_sort(all.begin(), all.end(), [](const Gap& a, const Gap& b) { return a.size < b.size - 1e-9; });
    std::vector<size_t> group(items.size());
    std::iota(group.begin(), group.end(), size_t(0));
    for (const auto& g : all) {
        if (out.lines.size() >= kMost) break;
        const size_t a = group[g.a], b = group[g.b];
        if (a == b) continue; // the steps between them say it already
        for (auto& x : group) if (x == b) x = a;
        out.lines.push_back({g.p, g.q, mm(g.size)});
    }
}
Measured sizesOn(const std::vector<TopoDS_Shape>& items) {
    Measured out;
    std::vector<gp_Pnt> centres; // of the arcs so far
    for (size_t i = 0; i < items.size(); ++i) try { // one that cannot be measured does not take the others with it
        const auto& s = items[i];
        if (endless(s) || s.ShapeType() == TopAbs_VERTEX) continue;
        describe(s, "", out);
        if (s.ShapeType() == TopAbs_FACE) {
            const auto& face = TopoDS::Face(s);
            const gp_Pnt at = middle(face);
            out.sizes.push_back({at, at, text(areaOf(face), " mm²")});
            if (const BRepAdaptor_Surface f(face); f.GetType() == GeomAbs_Cone) out.sizes.push_back({at, at, text(2 * std::abs(f.Cone().SemiAngle()) * kDegrees, "°")});
            continue;
        }
        const BRepAdaptor_Curve c(TopoDS::Edge(s));
        if (c.GetType() == GeomAbs_Circle && out.sizes.size() > 1 && out.sizes.back().turn > 0) { // the radii of arcs around the same centre go different ways
            constexpr double kWhere[] = {0.65, 0.35, 0.85, 0.15};
            const gp_Pnt at = c.Circle().Location();
            const auto same = std::count_if(centres.begin(), centres.end(), [&](const gp_Pnt& p) { return p.Distance(at) < 1e-6; });
            centres.push_back(at);
            out.sizes[out.sizes.size() - 2].second = c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) * kWhere[same % 4]);
        }
        if (c.GetType() == GeomAbs_Circle) { const gp_Pnt at = c.Value(c.FirstParameter() + (c.LastParameter() - c.FirstParameter()) / 4); out.sizes.push_back({at, at, mm(lengthOf(TopoDS::Edge(s)))}); }
        if (c.GetType() != GeomAbs_Line) continue;
        for (size_t k = 0; k < i; ++k) { // the angle inside the corner of two straight edges
            if (items[k].ShapeType() != TopAbs_EDGE || endless(items[k]) || BRepAdaptor_Curve(TopoDS::Edge(items[k])).GetType() != GeomAbs_Line) continue;
            TopoDS_Vertex shared;
            if (!TopExp::CommonVertex(TopoDS::Edge(items[k]), TopoDS::Edge(s), shared)) continue;
            const gp_Pnt p = BRep_Tool::Pnt(shared);
            const gp_Vec u(p, middle(TopoDS::Edge(items[k]))), v(p, middle(TopoDS::Edge(s)));
            if (u.Magnitude() > 1e-9 && v.Magnitude() > 1e-9) out.sizes.push_back(corner(p, u, v, u.Angle(v), 2 * std::min(u.Magnitude(), v.Magnitude())));
        }
    } catch (const Standard_Failure&) {}
    if (items.size() == 2) try {
        Measured two;
        between(items[0], items[1], two);
        if (two.lines.size() > 1) two.lines.resize(1); // the distance itself
        out.lines = two.lines;
        TopoDS_Vertex corner;
        const bool met = items[0].ShapeType() == TopAbs_EDGE && items[1].ShapeType() == TopAbs_EDGE && TopExp::CommonVertex(TopoDS::Edge(items[0]), TopoDS::Edge(items[1]), corner);
        if (!met) out.sizes.insert(out.sizes.end(), two.sizes.begin(), two.sizes.end());
    } catch (const Standard_Failure&) {}
    if (items.size() > 2) try { gaps(items, out); } catch (const Standard_Failure&) {}
    out.rows.clear();
    return out;
}

} // namespace tabcad
