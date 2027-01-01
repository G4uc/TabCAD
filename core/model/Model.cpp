#include "Model.h"
#include "Hole.h"
#include "Taper.h"
#include "core/sketch/Svg.h"
#include <BRepAdaptor_Curve.hxx>
#include <BRepAdaptor_Surface.hxx>
#include <BRepBndLib.hxx>
#include <BRepBuilderAPI_MakeFace.hxx>
#include <BRepGProp.hxx>
#include <GProp_GProps.hxx>
#include <BRepPrimAPI_MakeBox.hxx>
#include <BRep_Tool.hxx>
#include <Bnd_Box.hxx>
#include <Standard_Failure.hxx>
#include <TopExp.hxx>
#include <TopExp_Explorer.hxx>
#include <TopTools_IndexedDataMapOfShapeListOfShape.hxx>
#include <TopoDS.hxx>
#include <set>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <iterator>
#include <sstream>
#include <gp_Ax2.hxx>
#include <gp_Circ.hxx>
#include <cstdlib>
#include <gp_Cone.hxx>
#include <gp_Cylinder.hxx>
#include <gp_Pln.hxx>

namespace tabcad {
bool replaceWord(std::string& t, const std::string& from, const std::string& to) { // true when it was there
    const auto part = [](char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_'; };
    bool any = false;
    for (size_t p = 0; (p = t.find(from, p)) != std::string::npos;) {
        size_t start = p, end = p + from.size();
        while (start > 0 && part(t[start - 1])) --start;
        while (end < t.size() && part(t[end])) ++end;
        if (start == p && end == p + from.size()) { t.replace(p, from.size(), to); p += to.size(); any = true; } else p = end;
    }
    return any;
}
namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kMaxSize = 100000; // mm
constexpr int kMostCopies = 200; // bodies in one pattern, so that a tablet can still hold them
const char* const kExpressions[] = {"length", "width", "height", "distance", "distance2", "angle", "thickness", "depth", "radius", "offset", "taper", "x", "y", "z", "turnx", "turny", "turnz", "gap", "count", "count2", "rise", "turns", "groovewidth", "opacity",
    "turn", "slide", "slide2", "way", "turnlow", "turnhigh", "slidelow", "slidehigh", "slide2low", "slide2high", "tilt", "linka", "linkb"};
template <class... T> std::string format(const char* f, T... v) { char b[200]; std::snprintf(b, sizeof b, f, v...); return b; }

// "3:12,-14" -> 3 and "12,-14"
bool split(const std::string& name, int& step, std::string& rest) {
    const size_t colon = name.find(':', 2);
    if (colon == std::string::npos) return false;
    step = std::atoi(name.c_str() + 2);
    rest = name.substr(colon + 1);
    return true;
}
const char* const kNoFace = "A face that this step used does not exist any more.";
Combine combineOf(const std::string& o) { return o == "cut" ? Combine::Cut : o == "intersect" ? Combine::Intersect : o == "new" ? Combine::NewBody : Combine::Join; }
double reach(const Body& body, const std::vector<ProfileFace>& profiles) { // farther than anything there is
    Bnd_Box box;
    if (!body.empty()) BRepBndLib::Add(body.shape, box);
    for (const auto& p : profiles) BRepBndLib::Add(p.face, box);
    return box.IsVoid() ? 1000 : std::sqrt(box.SquareExtent()) + 10;
}
// Puts the points of a projected curve where its edge is now.
// A round edge that is not parallel to the sketch becomes an ellipse in it, any other curve a spline through points of it, and what is seen
// from its side a line. False when it is only a point there, or no longer the kind of curve that it was.
bool layBent(Sketch& s, const gp_Ax3& plane, const BRepAdaptor_Curve& c, int& id) {
    const double u0 = c.FirstParameter(), u1 = c.LastParameter();
    const auto at = [&](double u) { return flat(plane, c.Value(u)); };
    const SketchCurve* known = s.curve(id);
    if (!known && id) return false;
    const SketchCurve was = known ? *known : SketchCurve{};
    const auto put = [&](int p, Dot where) {
        for (auto& q : s.points) if (p ? q.id == p : q.fixed && size(q.at - where) < 1e-7) { q.at = where; return q.id; }
        p = s.addPoint(where);
        s.points.back().fixed = true;
        return p;
    };
    const auto done = [&] { if (!known) { s.curves.back().fixed = true; id = s.curves.back().id; } return true; };
    constexpr int kLook = 64;
    Dot low = at(u0), high = low; // the ends when it is seen from its side
    double most = 0, off = 0;
    const Dot first = low;
    for (int i = 1; i <= kLook; ++i) { const Dot p = at(u0 + (u1 - u0) * i / kLook); if (size(p - first) > most) { most = size(p - first); high = p; } }
    if (most < 1e-6) return false;
    const Dot way = (high - first) * (1 / most);
    double from = 0, to = 0;
    for (int i = 0; i <= kLook; ++i) { const Dot d = at(u0 + (u1 - u0) * i / kLook) - first; const double t = dot(d, way); off = std::max(off, size(d - way * t)); from = std::min(from, t); to = std::max(to, t); }
    const bool round = c.GetType() == GeomAbs_Circle || c.GetType() == GeomAbs_Ellipse;
    if (off < 1e-6 && !round) {
        if (known && was.kind != CurveKind::Line) return false;
        const int a = put(was.a, first + way * from), b = put(was.b, first + way * to);
        if (!known) s.addLine(a, b);
        return done();
    }
    if (round) {
        const gp_Ax2 own = c.GetType() == GeomAbs_Circle ? c.Circle().Position() : c.Ellipse().Position();
        const double big = c.GetType() == GeomAbs_Circle ? c.Circle().Radius() : c.Ellipse().MajorRadius(), small = c.GetType() == GeomAbs_Circle ? big : c.Ellipse().MinorRadius();
        const Dot middle = flat(plane, own.Location()), a = flat(plane, own.Location().Translated(gp_Vec(own.XDirection()) * big)) - middle, b = flat(plane, own.Location().Translated(gp_Vec(own.YDirection()) * small)) - middle;
        const double turn = std::atan2(2 * dot(a, b), dot(a, a) - dot(b, b)) / 2, turned = a.x * b.y - a.y * b.x;
        const Dot major = a * std::cos(turn) + b * std::sin(turn);
        Dot minor = b * std::cos(turn) - a * std::sin(turn);
        const bool full = u1 - u0 > 2 * kPi - 1e-9;
        if (size(minor) < 1e-6) { // from its side
            if (known && was.kind != CurveKind::Line) return false;
            const Dot along = major * (1 / size(major));
            double l = 1e300, h = -1e300;
            const auto reach = [&](double u) { const double t = dot(at(u) - middle, along); l = std::min(l, t); h = std::max(h, t); };
            reach(u0);
            reach(u1);
            for (int k = -4; k <= 8; ++k) if (const double u = turn + k * kPi; u > u0 && u < u1) reach(u); // where it turns back
            const int p = put(was.a, middle + along * l), q = put(was.b, middle + along * h);
            if (!known) s.addLine(p, q);
            return done();
        }
        if (major.x * minor.y - major.y * minor.x < 0) minor = minor * -1.;
        if (known && (was.kind != CurveKind::Ellipse || was.through.size() != 2 || (was.a == 0) != full)) return false;
        const int centre = put(was.c, middle), p = put(known ? was.through[0] : 0, middle + major), q = put(known ? was.through[1] : 0, middle + minor);
        const int e0 = full ? 0 : put(was.a, at(turned > 0 ? u0 : u1)), e1 = full ? 0 : put(was.b, at(turned > 0 ? u1 : u0));
        if (!known) s.addEllipse(centre, p, q, e0, e1);
        return done();
    }
    const bool closed = size(at(u1) - first) < 1e-7;
    if (known && (was.kind != CurveKind::Spline || was.through.size() < 3 || (was.a == 0) != closed)) return false;
    const int parts = known ? int(was.through.size()) - 1 : std::clamp(4 * c.NbIntervals(GeomAbs_C2), 12, 48);
    std::vector<Dot> dots;
    for (int i = 0; i <= parts; ++i) dots.push_back(at(u0 + (u1 - u0) * i / parts));
    for (int i = 0; i < parts; ++i) if (size(dots[size_t(i) + 1] - dots[size_t(i)]) < 1e-6) return false; // it stands still there, as a coil seen from its side
    std::vector<int> through;
    for (int i = 0; i < parts + (closed ? 0 : 1); ++i) through.push_back(put(known ? was.through[size_t(i)] : 0, dots[size_t(i)]));
    if (closed) through.push_back(through.front());
    if (!known) s.addSpline(through);
    return done();
}
bool lay(Sketch& s, const gp_Ax3& plane, const TopoDS_Edge& edge, int& id) {
    const BRepAdaptor_Curve c(edge);
    const auto at = [&](double u) { return flat(plane, c.Value(u)); };
    const double u0 = c.FirstParameter(), u1 = c.LastParameter();
    const auto put = [&](int& p, Dot where) {
        for (auto& q : s.points) if (p ? q.id == p : q.fixed && size(q.at - where) < 1e-7) { q.at = where; p = q.id; return; }
        p = s.addPoint(where);
        s.points.back().fixed = true;
    };
    SketchCurve* known = nullptr;
    for (auto& k : s.curves) if (k.id == id) known = &k;
    const auto finish = [&] { s.curves.back().fixed = true; id = s.curves.back().id; return true; };
    if (c.GetType() == GeomAbs_Line) {
        const Dot a = at(u0), b = at(u1);
        if (size(b - a) < 1e-6) { // seen from its end
            if (known) return false;
            put(id, a);
            return true;
        }
        int pa = known ? known->a : 0, pb = known ? known->b : 0;
        if ((known && known->kind != CurveKind::Line) || (!known && id)) return false;
        put(pa, a);
        put(pb, b);
        if (known) return true;
        s.addLine(pa, pb);
        return finish();
    }
    if (c.GetType() != GeomAbs_Circle || std::abs(std::abs(c.Circle().Axis().Direction().Dot(plane.Direction())) - 1) > 1e-9) return layBent(s, plane, c, id);
    const gp_Circ circle = c.Circle();
    const double side = circle.Axis().Direction().Dot(plane.Direction());
    const bool full = u1 - u0 > 2 * kPi - 1e-9;
    if ((known && known->kind != (full ? CurveKind::Circle : CurveKind::Arc)) || (!known && id)) return false;
    int centre = known ? known->c : 0, pa = known ? known->a : 0, pb = known ? known->b : 0;
    put(centre, flat(plane, circle.Location()));
    if (!full) { put(pa, at(side > 0 ? u0 : u1)); put(pb, at(side > 0 ? u1 : u0)); }
    if (known) { for (auto& k : s.curves) if (k.id == id) k.r = circle.Radius(); return true; }
    if (full) s.addCircle(centre, circle.Radius()); else s.addArc(centre, pa, pb);
    s.curves.back().r = circle.Radius();
    return finish();
}
// The curves that continue the line of `first` on both sides, as far as there is only one way to go
std::vector<int> chainOf(const Sketch& s, int first) {
    std::vector<int> chain;
    const auto* start = s.curve(first);
    if (!start || isClosed(*start)) return chain;
    for (int from : {start->b, start->a}) {
        for (int now = first;;) {
            const SketchCurve* next = nullptr;
            int ways = 0;
            for (const auto& c : s.curves) if (c.id != now && !c.construction && !isClosed(c) && (size(s.at(c.a) - s.at(from)) < 1e-6 || size(s.at(c.b) - s.at(from)) < 1e-6)) { next = &c; ++ways; }
            if (ways != 1 || next->id == first || std::find(chain.begin(), chain.end(), next->id) != chain.end()) break;
            chain.push_back(now = next->id);
            from = size(s.at(next->a) - s.at(from)) < 1e-6 ? next->b : next->a;
        }
    }
    return chain;
}
} // namespace

std::vector<const Item*> Feature::with(const std::string& role) const {
    std::vector<const Item*> v;
    for (const auto& i : items) if (i.role == role) v.push_back(&i);
    return v;
}
int Model::find(int id) const {
    for (size_t i = 0; i < steps.size(); ++i) if (steps[i]->feature->id == id) return int(i);
    return -1;
}
int Model::nextId() const {
    int id = 0;
    for (const auto& s : steps) id = std::max(id, s->feature->id + 1);
    return id;
}
bool Model::uses(size_t step, int sketchId) const {
    const auto& f = *steps[step]->feature;
    return !f.suppressed && std::any_of(f.items.begin(), f.items.end(), [&](const Item& i) { int id = 0; std::string rest; return (i.name[0] == 'r' || i.name[0] == 'c' || i.name[0] == 'w' || i.name[0] == 'x') && split(i.name, id, rest) && id == sketchId; });
}

bool Model::leans(size_t step, int id) const {
    const auto& f = *steps[step]->feature;
    if (f.value("link") == std::to_string(id)) return true; // a joint that follows another one
    const auto on = [&](const Item& i) {
        const std::string& n = i.name;
        if (n.size() < 3) return false;
        if (n[0] == 'r' || n[0] == 'c' || n[0] == 'w' || n[0] == 'x') return std::atoi(n.c_str() + 2) == id;
        if (n[0] != 'f' && n[0] != 'e') return false;
        for (size_t at = 2; at != std::string::npos; at = n.find('|', at)) { // of an edge the faces beside it
            if (n[at] == '|') ++at;
            if (at < n.size() && n[at] >= '0' && n[at] <= '9' && std::atoi(n.c_str() + at) == id) return true;
        }
        return false;
    };
    return std::any_of(f.items.begin(), f.items.end(), on) || std::any_of(f.projections.begin(), f.projections.end(), [&](const Projection& p) { return on(p.edge); });
}
namespace { bool free(const Step& s) { return s.isSketch() || s.isConstruction(); } } // it does not touch the bodies
std::vector<size_t> Model::withStep(size_t step, size_t before, size_t& first) const {
    std::vector<size_t> all{step};
    first = std::max<size_t>(1, before);
    for (size_t i = step; i-- > first;) {
        const Step& s = *steps[i];
        if (s.feature->kind == "box" && !free(*steps[step])) { first = i + 1; break; } // it is always the first body
        if (std::none_of(all.begin(), all.end(), [&](size_t k) { return leans(k, s.feature->id); })) continue;
        if (!free(s)) { first = i + 1; break; }
        all.insert(all.begin(), i);
    }
    return all;
}
void Model::room(size_t step, size_t& first, size_t& last) const {
    withStep(step, 1, first);
    const bool block = steps[step]->feature->kind == "box";
    for (last = step + 1; last < steps.size() && !leans(last, steps[step]->feature->id) && (!block || free(*steps[last]));) ++last;
}
int Model::reorder(size_t step, size_t before, std::string& error) {
    if (step < 1 || step >= steps.size() || before < 1 || before > steps.size()) { error = "This step cannot be moved."; return -1; }
    if (before == step || before == step + 1) { error = "Nothing to change."; return -1; }
    size_t first = 0, last = 0;
    room(step, first, last);
    if (before < first) { error = "This step needs something that a step above it makes, so it cannot go up there."; return -1; }
    if (before > last) { error = "A step above that place needs this one, so it cannot go down there."; return -1; }
    const auto moving = before < step ? withStep(step, before, first) : std::vector<size_t>{step};
    const bool still = std::all_of(moving.begin(), moving.end(), [&](size_t i) { return steps[i]->body.shape.IsSame(steps[i - 1]->body.shape); });
    std::vector<StepPtr> next, some;
    for (const size_t i : moving) some.push_back(steps[i]);
    for (size_t i = 0; i <= steps.size(); ++i) {
        if (i == before) next.insert(next.end(), some.begin(), some.end());
        if (i < steps.size() && std::find(moving.begin(), moving.end(), i) == moving.end()) next.push_back(steps[i]);
    }
    std::vector<int> broken; // before that already
    for (const auto& s : steps) if (!s->error.empty()) broken.push_back(s->feature->id);
    const int id = steps[step]->feature->id;
    const size_t low = std::min(before, moving.front()), high = std::max(before, step + 1);
    steps = std::move(next);
    bool same = still; // what makes no change to the body leaves all others as they are
    if (same) for (size_t i = low; i < high; ++i) if (std::any_of(some.begin(), some.end(), [&](const StepPtr& s) { return s->feature == steps[i]->feature; })) {
        steps[i] = std::make_shared<const Step>(compute(steps[i]->feature, i));
        same = same && steps[i]->body.shape.IsSame(steps[i - 1]->body.shape);
    }
    if (same) relabel(); else computeFrom(low, true);
    for (const auto& s : steps) if (!s->error.empty() && std::find(broken.begin(), broken.end(), s->feature->id) == broken.end()) { error = "In that order a step could not be done: " + s->error; return -1; }
    return find(id);
}

gp_Ax3 facePlane(const gp_Pnt& on, const gp_Dir& up) {
    // X is horizontal and Y points up; the origin of the part is the origin of the sketch.
    const gp_Dir x = std::abs(up.Z()) > 0.9999 ? gp_Dir(1, 0, 0) : gp_Dir(gp_Vec(0, 0, 1).Crossed(gp_Vec(up)));
    const gp_Vec v(gp_Pnt(0, 0, 0), on);
    return gp_Ax3(gp_Pnt(0, 0, 0).Translated(gp_Vec(up) * v.Dot(gp_Vec(up))), up, x);
}
// Does something that was drawn hold on to this curve or point of the body?
static bool leanedOn(const Sketch& s, int id) {
    const SketchCurve* c = s.curve(id);
    std::set<int> its{id};
    if (c) for (int p : {c->a, c->b, c->c}) if (p && p != Sketch::kOrigin) its.insert(p);
    if (c) its.insert(c->through.begin(), c->through.end());
    for (const auto& r : s.rules) for (int i : r.items) if (its.count(i)) return true;
    for (const auto& o : s.curves) if (!o.fixed) {
        for (int p : {o.a, o.b, o.c}) if (its.count(p)) return true;
        for (int p : o.through) if (its.count(p)) return true;
    }
    return std::any_of(s.texts.begin(), s.texts.end(), [&](const SketchText& t) { return its.count(t.at) > 0; });
}
bool project(Sketch& s, const gp_Ax3& plane, const TopoDS_Edge& edge, int& id) {
    id = 0;
    return lay(s, plane, edge, id);
}

// The plane through these points that looks most like `up`. Two points: it leans only along the line between them. False when there is none.
bool leaning(const std::vector<gp_Pnt>& through, const gp_Dir& up, gp_Ax3& plane) {
    const gp_Pnt first = through[0];
    gp_Vec along, across;
    for (const auto& p : through) if (const gp_Vec v(first, p); v.Magnitude() > along.Magnitude()) along = v;
    if (along.Magnitude() < 1e-6) return false;
    const gp_Dir line(along);
    for (const auto& p : through) if (const gp_Vec v(first, p), side = v - gp_Vec(line) * v.Dot(gp_Vec(line)); side.Magnitude() > across.Magnitude()) across = side;
    if (across.Magnitude() < 1e-6 * along.Magnitude() + 1e-6) across = gp_Vec(up).Crossed(along);
    if (across.Magnitude() < 1e-6 * along.Magnitude()) return false; // one right above the other
    gp_Dir normal(along.Crossed(across));
    if (normal.Dot(up) < 0) normal.Reverse();
    if (normal.Dot(up) < 1e-6) return false;
    for (const auto& p : through) if (std::abs(gp_Vec(first, p).Dot(gp_Vec(normal))) > 1e-4) return false;
    plane = facePlane(first, normal);
    return true;
}
std::string Model::locate(const Feature& f, const Body& body, size_t count, Step& out) const {
    const auto on = f.with("plane");
    if (on.empty()) return "Select a plane or a flat face.";
    gp_Ax3 plane;
    if (const auto e = planeOf(*on[0], body, count, plane); !e.empty()) return e == kNoFace ? "The face of this sketch does not exist any more." : e;
    if (on.size() > 1 && std::all_of(on.begin(), on.end(), [](const Item* i) { return i->name[0] == 'f'; })) { // leaning: through the middles of all these faces
        std::vector<gp_Pnt> middles;
        for (const auto* i : on) {
            const TopoDS_Face face = i->name[0] == 'f' ? findFace(body, i->name.substr(2), i->near) : TopoDS_Face();
            if (face.IsNull()) return "The face of this sketch does not exist any more.";
            GProp_GProps area;
            BRepGProp::SurfaceProperties(face, area);
            middles.push_back(area.CentreOfMass());
        }
        if (!leaning(middles, plane.Direction(), plane)) return "No plane goes through the middles of these faces.";
    }
    const Value offset = parameters.value(f.value("offset", "0"));
    if (!offset.ok()) return offset.error;
    plane.SetLocation(plane.Location().Translated(gp_Vec(plane.Direction()) * offset.number));
    out.plane = plane;
    return {};
}

std::string Model::placeSvg(const Feature& f, const Body& body, size_t count, Step& out) const {
    if (const auto e = locate(f, body, count, out); !e.empty()) return e;
    std::string problem;
    const auto number = [&](const char* key, const char* name, double low, double high, const char* first) {
        const Value v = parameters.value(f.value(key, first));
        if (!problem.empty()) return v.number;
        if (!v.ok()) problem = v.error;
        else if (v.number < low || v.number > high) problem = format("The %s can be from %g to %g.", name, low, high);
        return v.number;
    };
    const double size = std::strtod(f.value("size").c_str(), nullptr), wide = number("width", "width", 0.01, kMaxSize, "0"), x = number("x", "X distance", -kMaxSize, kMaxSize, "0"), y = number("y", "Y distance", -kMaxSize, kMaxSize, "0"), angle = number("angle", "angle", -360, 360, "0");
    if (!problem.empty()) return problem;
    if (!(size > 0) || f.sketch.curves.empty()) return "The SVG is missing.";
    Sketch s;
    const std::string flip = f.value("flip", "0");
    addSvg(s, f.sketch, {{x, y}, wide / size, angle, flip == "1" || flip == "3", flip == "2" || flip == "3"});
    out.pulls = {gp_Ax1(out.plane.Location(), out.plane.XDirection()), gp_Ax1(out.plane.Location(), out.plane.YDirection())};
    out.sketch = std::make_shared<const Sketch>(std::move(s));
    return {};
}

const Step* Model::construction(const std::string& name, size_t count) const {
    const int at = find(std::atoi(name.c_str() + 2));
    if (at < 0 || size_t(at) >= count) return nullptr;
    const Step& s = *steps[size_t(at)];
    return s.stands() && (name[0] == 'w' ? s.isPlane() : s.isAxis()) ? &s : nullptr;
}

std::string Model::planeOf(const Item& item, const Body& body, size_t count, gp_Ax3& plane) const {
    const std::string& name = item.name;
    if (name == "p:XY") plane = gp_Ax3(gp_Pnt(), gp_Dir(0, 0, 1), gp_Dir(1, 0, 0));
    else if (name == "p:XZ") plane = gp_Ax3(gp_Pnt(), gp_Dir(0, -1, 0), gp_Dir(1, 0, 0));
    else if (name == "p:YZ") plane = gp_Ax3(gp_Pnt(), gp_Dir(1, 0, 0), gp_Dir(0, 1, 0));
    else {
        if (name[0] == 'w') {
            const Step* s = construction(name, count);
            if (!s) return "The plane that this step used does not exist any more.";
            plane = s->plane;
            return {};
        }
        if (name[0] == 'c') { // upright on the sketch, through a line of it
            int id = 0;
            std::string rest;
            const int at = split(name, id, rest) ? find(id) : -1;
            const SketchCurve* c = at < 0 || size_t(at) >= count || !steps[size_t(at)]->sketch ? nullptr : steps[size_t(at)]->sketch->curve(std::atoi(rest.c_str()));
            if (!c) return "The line that this step used does not exist any more.";
            if (c->kind != CurveKind::Line) return "Select a straight line, a plane or a flat face.";
            const Step& s = *steps[size_t(at)];
            const gp_Pnt a = place(s.plane, s.sketch->at(c->a)), b = place(s.plane, s.sketch->at(c->b));
            if (a.Distance(b) < 1e-7) return "This line is too short.";
            plane = gp_Ax3(a, gp_Dir(gp_Vec(s.plane.Direction()).Crossed(gp_Vec(a, b))), gp_Dir(gp_Vec(a, b)));
            return {};
        }
        if (name[0] != 'f') return "Select a plane, a flat face or a line of a sketch.";
        const TopoDS_Face face = findFace(body, name.substr(2), item.near);
        ProfileFace p;
        if (face.IsNull()) return kNoFace;
        if (!profileFace(body, face, p)) return "A flat face is needed here.";
        plane = facePlane(middle(face), p.up);
    }
    return {};
}

std::string Model::profiles(const Feature& f, const Body& body, size_t count, bool separate, std::vector<ProfileFace>& out) const {
    std::vector<std::pair<int, std::vector<int>>> chosen; // sketch step, regions
    for (const Item* i : f.with("profile")) {
        if (i->name[0] == 'f') {
            ProfileFace p;
            const TopoDS_Face face = findFace(body, i->name.substr(2), i->near);
            if (face.IsNull()) return "The face that this step used does not exist any more.";
            if (!profileFace(body, face, p)) return "Only flat faces can be used as a profile.";
            out.push_back(p);
            continue;
        }
        int id = 0;
        std::string key;
        if (i->name[0] != 'r' || !split(i->name, id, key)) return "Select a closed area of a sketch, or a flat face.";
        const int at = find(id);
        if (at < 0 || size_t(at) >= count || !steps[size_t(at)]->sketch) return "The sketch that this step used does not exist any more.";
        const Step& s = *steps[size_t(at)];
        if (key[0] == 't') { // all parts of a text
            std::vector<int> parts;
            for (size_t k = 0; k < s.regions->size(); ++k) if ((*s.regions)[k].key == key) parts.push_back(int(k));
            if (parts.empty()) return "The text that this step used does not exist any more.";
            if (separate) return "A text cannot be used here.";
            const auto known = std::find_if(chosen.begin(), chosen.end(), [&](const auto& c) { return c.first == at; });
            auto& to = known == chosen.end() ? chosen.emplace_back(at, std::vector<int>()).second : known->second;
            for (int k : parts) if (std::find(to.begin(), to.end(), k) == to.end()) to.push_back(k);
            continue;
        }
        const int region = findRegion(*s.sketch, *s.regions, key, {i->near.X(), i->near.Y()});
        if (region < 0) return "The area that this step used is not closed any more.";
        const auto group = std::find_if(chosen.begin(), chosen.end(), [&](const auto& c) { return c.first == at; });
        if (separate || group == chosen.end()) chosen.push_back({at, {region}});
        else if (std::find(group->second.begin(), group->second.end(), region) == group->second.end()) group->second.push_back(region);
    }
    for (const auto& [at, regions] : chosen) {
        const Step& s = *steps[size_t(at)];
        for (const auto& r : joinRegions(*s.sketch, *s.regions, regions)) out.push_back(profileFace(*s.sketch, r, s.plane));
    }
    if (out.empty()) return "Select a closed area of a sketch, or a flat face.";
    if (const std::string wall = f.kind == "extrude" ? f.value("wall", "0") : "0"; wall != "0") {
        const Value v = parameters.value(f.value("thickness"));
        if (!v.ok()) return v.error;
        if (v.number < 0.01 || v.number > kMaxSize) return format("The %s can be from %g to %g.", "thickness", 0.01, kMaxSize);
        std::vector<ProfileFace> rings;
        for (const auto& p : out) if (!thinned(p, wall == "out" ? v.number : wall == "mid" ? v.number / 2 : 0, wall == "in" ? v.number : wall == "mid" ? v.number / 2 : 0, rings)) return "There is no room for a wall of this thickness.";
        out = std::move(rings);
    }
    return {};
}

std::string Model::untilOf(const Feature& f, const Body& body, size_t count, TopoDS_Face& target) const {
    const auto on = f.with("until");
    if (on.empty()) return "Select the surface where it ends.";
    if (on[0]->name[0] == 'f') { target = findFace(body, on[0]->name.substr(2), on[0]->near); return target.IsNull() ? kNoFace : ""; }
    gp_Ax3 plane;
    if (const auto why = planeOf(*on[0], body, count, plane); !why.empty()) return why;
    target = BRepBuilderAPI_MakeFace(gp_Pln(plane)).Face();
    return {};
}

// Where holes begin and in which direction they go
std::string Model::holesAt(const Feature& f, const Body& body, size_t count, double x, double y, std::vector<gp_Ax1>& at, std::vector<gp_Ax1>& pulls) const {
    const char* const wrong = "Select a flat face, a round edge or a circle of a sketch.";
    Bnd_Box box;
    BRepBndLib::Add(body.shape, box, Standard_False);
    for (const Item* i : f.with("at")) {
        gp_Ax3 frame; // its z leads out of the material
        const char kind = i->name[0];
        if (kind == 'f' || kind == 'e') {
            const TopoDS_Shape on = kind == 'f' ? TopoDS_Shape(findFace(body, i->name.substr(2), i->near)) : TopoDS_Shape(findEdge(body, i->name.substr(2), i->near));
            if (on.IsNull()) return kind == 'f' ? kNoFace : "An edge that this step used does not exist any more.";
            if (kind == 'f' ? BRepAdaptor_Surface(TopoDS::Face(on)).GetType() != GeomAbs_Plane : BRepAdaptor_Curve(TopoDS::Edge(on)).GetType() != GeomAbs_Circle) return wrong;
            Mount m;
            if (!mountOn(body, on, m)) return wrong;
            frame = m.frame;
            if (kind == 'e') { // the flat face beside it tells the side
                TopTools_IndexedDataMapOfShapeListOfShape around;
                TopExp::MapShapesAndAncestors(body.shape, TopAbs_EDGE, TopAbs_FACE, around);
                if (around.Contains(on)) for (const auto& face : around.FindFromKey(on)) if (ProfileFace p; profileFace(body, TopoDS::Face(face), p) && p.up.IsParallel(frame.Direction(), 1e-6)) { if (p.up.IsOpposite(frame.Direction(), 1e-6)) frame = gp_Ax3(frame.Location(), p.up, frame.XDirection()); break; }
            }
        } else if (kind == 'c' || kind == 'r') {
            int id = 0;
            std::string rest;
            const int step = split(i->name, id, rest) ? find(id) : -1;
            if (step < 0 || size_t(step) >= count || !steps[size_t(step)]->sketch) return "The sketch that this step used does not exist any more.";
            const Step& s = *steps[size_t(step)];
            const SketchCurve* c = nullptr;
            if (kind == 'c') c = s.sketch->curve(std::atoi(rest.c_str()));
            else if (const int r = findRegion(*s.sketch, *s.regions, rest, {i->near.X(), i->near.Y()}); r >= 0) for (const auto& piece : (*s.regions)[size_t(r)].outer) {
                const SketchCurve* k = s.sketch->curve(piece.curve);
                if (!k || (c && c != k)) return wrong;
                c = k;
            }
            if (!c) return "A curve that this step used does not exist any more.";
            if (c->kind != CurveKind::Circle && c->kind != CurveKind::Arc) return wrong;
            frame = s.plane;
            frame.SetLocation(place(s.plane, s.sketch->at(c->c)));
            // To the side where the body is
            const auto corner = [&](bool most) { double best = -1e300; const gp_Pnt a = box.CornerMin(), b = box.CornerMax(); for (int k = 0; k < 8; ++k) best = std::max(best, (most ? 1 : -1) * gp_Vec(frame.Location(), gp_Pnt(k & 1 ? a.X() : b.X(), k & 2 ? a.Y() : b.Y(), k & 4 ? a.Z() : b.Z())).Dot(gp_Vec(frame.Direction()))); return best; };
            if (corner(false) < 1e-3 && corner(true) > 1e-3) frame = gp_Ax3(frame.Location(), frame.Direction().Reversed(), frame.XDirection());
        } else return wrong;
        if (f.value("flip") == "1") frame = gp_Ax3(frame.Location(), frame.Direction().Reversed(), frame.XDirection());
        if (pulls.empty()) pulls = {gp_Ax1(frame.Location(), frame.XDirection()), gp_Ax1(frame.Location(), frame.YDirection())};
        const gp_Ax1 hole(place(frame, {x, y}), frame.Direction().Reversed());
        if (std::none_of(at.begin(), at.end(), [&](const gp_Ax1& k) { return k.Location().Distance(hole.Location()) < 1e-6 && k.Direction().IsEqual(hole.Direction(), 1e-6); })) at.push_back(hole);
    }
    return at.empty() ? wrong : "";
}

std::string Model::label(const Feature& f, const std::map<std::string, double>& n) const {
    const auto number = [&](const char* k) { const auto v = n.find(k); return v == n.end() ? 0. : v->second; };
    if (f.kind == "new") return "New file";
    if (f.kind == "body") return f.value("name", "Body");
    if (f.kind == "box") return format("Box %g x %g x %g mm", number("length"), number("width"), number("height"));
    if (f.kind == "sketch") {
        int k = 1;
        for (const auto& s : steps) k += s->feature->kind == "sketch" && s->feature->id < f.id; // it keeps its number when it is moved
        return "Sketch " + std::to_string(k);
    }
    if (f.kind == "extrude") return f.value("extent") == "all" ? "Extrude through all" : f.value("extent") == "until" ? "Extrude up to a surface" : format("Extrude %g mm", number("distance"));
    if (f.kind == "revolve") return format("Revolve %g deg", number("angle"));
    if (f.kind == "insert") return f.value("name", "Part");
    if (f.kind == "svg") return f.value("name", "SVG");
    if (f.kind == "align") return "Align";
    if (f.kind == "joint" || f.kind == "asbuilt") {
        int k = 1;
        for (const auto& o : steps) k += o->isJoint() && o->feature->id < f.id && o->feature->value("type") == f.value("type");
        return jointName(jointKind(f.value("type", "rigid"))) + std::string(" ") + std::to_string(k);
    }
    if (f.kind == "rigidgroup") return "Rigid Group";
    if (f.kind == "ground") return "Ground";
    if (f.kind == "contact") return "Contact Set";
    if (f.kind == "sweep") return "Sweep";
    if (f.kind == "move") return f.value("copy") == "1" ? "Copy" : "Move";
    if (f.kind == "thread") return "Thread";
    if (f.kind == "mirror") return "Mirror";
    if (f.kind == "draft") return format("Draft %g deg", number("angle"));
    if (f.kind == "rib") return format("Rib %g mm", number("thickness"));
    if (f.kind == "combine") return "Combine";
    if (f.kind == "split") return "Split Body";
    if (f.kind == "rectangular") return "Rectangular Pattern";
    if (f.kind == "circular") return "Circular Pattern";
    if (f.kind == "loft") return "Loft";
    if (Step s; s.feature = std::make_shared<const Feature>(f), s.isConstruction()) {
        int k = 1;
        for (const auto& o : steps) if (o->feature->id < f.id) k += s.isPlane() ? o->isPlane() : s.isOrigin() ? o->isOrigin() : s.isAxis() ? o->isAxis() && !o->isOrigin() : o->isCanvas();
        return (s.isPlane() ? "Plane " : s.isOrigin() ? "Joint Origin " : s.isAxis() ? "Axis " : "Canvas ") + std::to_string(k);
    }
    if (f.kind == "hole") { const std::string type = f.value("type", "simple"); return type == "tap" ? "Tapped Hole" : type == "bore" ? "Counterbore" : type == "sink" ? "Countersink" : "Hole"; }
    if (f.kind == "shell") return format("Shell %g mm", number("thickness"));
    if (f.kind == "fillet") return format("Fillet %g mm", number("radius"));
    if (f.kind == "chamfer") return format("Chamfer %g mm", number("distance"));
    return "Unknown step";
}

// An edge can run either way; an angle around it must not depend on that
static gp_Ax1 upwards(gp_Ax1 a) {
    const gp_Dir d = a.Direction();
    for (const double v : {d.Z(), d.Y(), d.X()}) if (std::abs(v) > 1e-9) { if (v < 0) a.Reverse(); break; }
    return a;
}
// Planes and axes that only help to build
std::string Model::construct(const Feature& f, const Body& before, size_t count, const AxisOf& axisOf, const Number& number, const std::string& problem, Step& out) const {
    const auto planeAt = [&](const char* role, gp_Ax3& plane) -> std::string {
        const auto on = f.with(role);
        return on.empty() ? "Select a plane or a flat face." : planeOf(*on[0], before, count, plane);
    };
    if (f.kind == "offsetplane") {
        gp_Ax3 plane;
        if (const auto why = planeAt("plane", plane); !why.empty()) return why;
        const double d = number("distance", -kMaxSize, kMaxSize);
        if (!problem.empty()) return problem;
        gp_Pnt start = plane.Location();
        if (const auto on = f.with("plane"); on[0]->name[0] == 'f') start = on[0]->near.Translated(gp_Vec(plane.Direction()) * gp_Vec(on[0]->near, plane.Location()).Dot(gp_Vec(plane.Direction())));
        out.pulls = {gp_Ax1(start, plane.Direction())};
        plane.SetLocation(plane.Location().Translated(gp_Vec(plane.Direction()) * d));
        out.plane = plane;
        return {};
    }
    if (f.kind == "canvas") {
        gp_Ax3 plane;
        if (const auto why = planeAt("plane", plane); !why.empty()) return why;
        if (!f.picture) return "The picture is missing.";
        const double wide = number("width", 0.01, kMaxSize), x = number("x", -kMaxSize, kMaxSize), y = number("y", -kMaxSize, kMaxSize), a = number("angle", -360, 360), alpha = number("opacity", 1, 100);
        if (!problem.empty()) return problem;
        out.pulls = {gp_Ax1(plane.Location(), plane.XDirection()), gp_Ax1(plane.Location(), plane.YDirection())};
        plane.SetLocation(plane.Location().Translated(gp_Vec(plane.XDirection()) * x + gp_Vec(plane.YDirection()) * y));
        plane.Rotate(gp_Ax1(plane.Location(), plane.Direction()), a * kPi / 180);
        out.plane = plane;
        out.wide = wide;
        out.high = wide * f.picture->height / f.picture->width;
        out.alpha = alpha / 100;
        return {};
    }
    if (f.kind == "angleplane") {
        gp_Ax1 axis;
        if (const auto why = axisOf("axis", axis); !why.empty()) return why;
        const double a = number("angle", -360, 360);
        if (!problem.empty()) return problem;
        axis = upwards(axis);
        const gp_Dir along = axis.Direction();
        gp_Dir from; // without an angle the plane is level, or as level as the axis allows
        if (!f.with("plane").empty()) {
            gp_Ax3 plane;
            if (const auto why = planeAt("plane", plane); !why.empty()) return why;
            const gp_Vec n = gp_Vec(plane.Direction()), flat = n - gp_Vec(along) * n.Dot(gp_Vec(along));
            if (flat.Magnitude() < 1e-6) return "The axis must not be perpendicular to the plane.";
            from = gp_Dir(flat);
        } else {
            const gp_Vec n = along.IsParallel(gp::DZ(), 1e-6) ? gp_Vec(0, -1, 0) : gp_Vec(0, 0, 1);
            from = gp_Dir(n - gp_Vec(along) * n.Dot(gp_Vec(along)));
        }
        from.Rotate(axis, a * kPi / 180);
        out.plane = gp_Ax3(axis.Location(), from, along);
        return {};
    }
    if (f.kind == "linesplane") {
        gp_Ax1 a, b;
        if (const auto why = axisOf("axis", a); !why.empty()) return why;
        if (const auto why = axisOf("axis2", b); !why.empty()) return why;
        a = upwards(a);
        const gp_Vec along(a.Direction()), way(b.Direction()), from(a.Location(), b.Location()), apart = from - along * from.Dot(along); // square from the first line to a point of the second
        gp_Pnt on;
        gp_Vec n;
        if (a.Direction().IsParallel(b.Direction(), 1e-6)) {
            if (apart.Magnitude() < 1e-6) return "Both lines are at the same place.";
            n = along.Crossed(apart);
            on = a.Location().Translated(apart / 2);
        } else {
            n = along.Crossed(way);
            if (std::abs(from.Dot(n) / n.Magnitude()) > 1e-5) return "These lines do not cross and are not parallel, so no plane goes through both.";
            on = a.Location().Translated(along * (from.Crossed(way).Dot(n) / n.SquareMagnitude())); // where they cross
        }
        out.plane = gp_Ax3(on, upwards(gp_Ax1(on, gp_Dir(n))).Direction(), a.Direction());
        return {};
    }
    if (f.kind == "tangentplane") {
        const auto on = f.with("face");
        if (on.empty() || on[0]->name[0] != 'f') return "Select a round face.";
        const TopoDS_Face face = findFace(before, on[0]->name.substr(2), on[0]->near);
        if (face.IsNull()) return kNoFace;
        const BRepAdaptor_Surface s(face);
        if (s.GetType() != GeomAbs_Cylinder && s.GetType() != GeomAbs_Cone) return "Select a cylinder or a cone.";
        const double a = number("angle", -360, 360);
        if (!problem.empty()) return problem;
        const bool cone = s.GetType() == GeomAbs_Cone;
        const gp_Ax3 own = cone ? s.Cone().Position() : s.Cylinder().Position();
        const gp_Vec along(own.Direction()), x = along.IsParallel(gp_Vec(1, 0, 0), 1e-6) ? gp_Vec(0, 1, 0) : gp_Vec(1, 0, 0);
        gp_Dir out0(x - along * x.Dot(along)); // from the axis to where the plane touches
        out0.Rotate(upwards(gp_Ax1(gp_Pnt(), own.Direction())), a * kPi / 180);
        const double v = (s.FirstVParameter() + s.LastVParameter()) / 2, slope = cone ? s.Cone().SemiAngle() : 0;
        const double radius = cone ? s.Cone().RefRadius() + v * std::sin(slope) : s.Cylinder().Radius();
        const gp_Pnt touch = own.Location().Translated(along * (v * std::cos(slope)) + gp_Vec(out0) * radius);
        const gp_Dir up(gp_Vec(out0) * std::cos(slope) - along * std::sin(slope));
        out.plane = facePlane(touch, radius < 0 ? up.Reversed() : up);
        return {};
    }
    if (f.kind == "midplane" || f.kind == "crossaxis") {
        gp_Ax3 a, b;
        if (const auto why = planeAt("plane", a); !why.empty()) return why;
        if (const auto why = planeAt("plane2", b); !why.empty()) return why;
        const gp_Vec n(a.Direction()), m(b.Direction());
        const bool parallel = a.Direction().IsParallel(b.Direction(), 1e-6);
        const double low = n.Dot(gp_Vec(a.Location(), b.Location()));
        if (parallel && std::abs(low) < 1e-7) return "Both planes are at the same place.";
        if (parallel) {
            if (f.kind == "crossaxis") return "These planes are parallel, so they have no line in common.";
            a.SetLocation(a.Location().Translated(n * (low / 2)));
            out.plane = a;
            return {};
        }
        // The line that both share: from the first origin along its plane to the second plane
        const gp_Vec line = n.Crossed(m), way = line.Crossed(n);
        const gp_Pnt on = a.Location().Translated(way * (m.Dot(gp_Vec(a.Location(), b.Location())) / m.Dot(way)));
        const gp_Ax1 axis(on, gp_Dir(line));
        if (f.kind == "crossaxis") { out.axis = axis; return {}; }
        out.plane = gp_Ax3(on, gp_Dir(n - m), axis.Direction()); // both faces look outwards, so it lies between them
        return {};
    }
    if (f.kind == "normalaxis") {
        gp_Ax3 plane;
        if (const auto why = planeAt("plane", plane); !why.empty()) return why;
        gp_Pnt at = plane.Location();
        if (const auto on = f.with("plane"); on[0]->name[0] == 'f') {
            GProp_GProps middleOfFace;
            BRepGProp::SurfaceProperties(findFace(before, on[0]->name.substr(2), on[0]->near), middleOfFace);
            at = middleOfFace.CentreOfMass();
        }
        out.axis = gp_Ax1(at, plane.Direction());
        return {};
    }
    if (f.kind == "axis") return axisOf("axis", out.axis);
    if (f.kind == "jointorigin") {
        Mount m;
        if (const auto why = originOf(f, before, m); !why.empty()) return why;
        out.plane = m.frame;
        out.axis = m.frame.Axis();
        return {};
    }
    return "This step was made by a newer version.";
}

Step Model::compute(std::shared_ptr<const Feature> feature, size_t count, const Again* again) const {
    const Feature& f = *feature;
    Step out;
    out.feature = feature;
    out.numbers = numbers(f);
    Body before = count ? steps[count - 1]->body : Body(), apart;
    if (const std::string skip = f.value("skip"); !skip.empty() && !before.empty() && !again) { // bodies that were hidden take no part
        std::istringstream in(skip);
        const std::vector<std::string> hidden{std::istream_iterator<std::string>(in), {}};
        std::vector<std::string> others;
        for (const auto& k : bodyKeys(before)) if (std::find(hidden.begin(), hidden.end(), k) == hidden.end()) others.push_back(k);
        if (others.size() < bodyKeys(before).size()) { apart = without(before, others); before = without(before, hidden); }
    }
    std::map<std::string, double> n;
    std::string problem;
    // Reads a size; the first one that is wrong stops the step.
    const auto number = [&](const char* key, double low, double high) {
        const Value v = parameters.value(f.value(key));
        n[key] = v.number;
        if (!problem.empty()) return v.number;
        if (!v.ok()) problem = v.error;
        else if (v.number < low || v.number > high) {
            static const std::map<std::string, std::string> names = {{"x", "X distance"}, {"y", "Y distance"}, {"z", "Z distance"}, {"turnx", "X angle"}, {"turny", "Y angle"}, {"turnz", "Z angle"}, {"gap", "clearance"}, {"count", "quantity"}, {"count2", "second quantity"}, {"taper", "taper angle"}, {"rise", "pitch"}, {"turns", "number of turns"}, {"groovewidth", "width of the groove"}};
            const auto name = names.find(key);
            problem = format("The %s can be from %g to %g.", name == names.end() ? key : name->second.c_str(), low, high);
        }
        return v.number;
    };
    const std::string step = again ? again->step : std::to_string(f.id);
    const Body& onto = again ? again->onto : before; // what changes; faces and edges are looked for in `before`
    std::string called; // the size of a thread
    const auto run = [&]() -> Outcome {
        const auto stop = [](const std::string& why) { return Outcome{{}, why}; };
        const auto edgesOf = [&](const char* role, std::vector<TopoDS_Edge>& edges) -> std::string {
            const auto add = [&](const TopoDS_Edge& e) { if (std::none_of(edges.begin(), edges.end(), [&](const TopoDS_Edge& k) { return k.IsSame(e); })) edges.push_back(e); };
            for (const Item* i : f.with(role)) {
                int id = 0;
                std::string rest;
                if (i->name[0] == 'c' && split(i->name, id, rest)) {
                    const int at = find(id);
                    if (at < 0 || size_t(at) >= count || !steps[size_t(at)]->sketch) return "The sketch that this step used does not exist any more.";
                    const auto* c = steps[size_t(at)]->sketch->curve(std::atoi(rest.c_str()));
                    if (!c) return "A curve that this step used does not exist any more.";
                    edges.push_back(curveEdge(*steps[size_t(at)]->sketch, *c, steps[size_t(at)]->plane));
                } else if (i->name[0] == 'f') {
                    const TopoDS_Face face = findFace(before, i->name.substr(2), i->near);
                    if (face.IsNull()) return "A face that this step used does not exist any more.";
                    for (TopExp_Explorer e(face, TopAbs_EDGE); e.More(); e.Next()) // no poles and seams
                        if (const auto& edge = TopoDS::Edge(e.Current()); !BRep_Tool::Degenerated(edge) && !BRep_Tool::IsClosed(edge, face)) add(edge);
                } else if (i->name[0] == 'x') {
                    return "Select lines, arcs or edges, not an axis.";
                } else {
                    const TopoDS_Edge e = i->name[0] == 'e' ? findEdge(before, i->name.substr(2), i->near) : TopoDS_Edge();
                    if (e.IsNull()) return "An edge that this step used does not exist any more.";
                    add(e);
                }
            }
            return {};
        };
        const auto axisOf = [&](const char* role, gp_Ax1& axis) -> std::string {
            const auto picked = f.with(role);
            if (picked.empty()) return "Select an axis.";
            const std::string& name = picked[0]->name;
            if (name[0] == 'a') axis = gp_Ax1(gp_Pnt(), name == "a:X" ? gp_Dir(1, 0, 0) : name == "a:Y" ? gp_Dir(0, 1, 0) : gp_Dir(0, 0, 1));
            else if (name[0] == 'x') {
                const Step* s = construction(name, count);
                if (!s) return "The axis that this step used does not exist any more.";
                axis = s->axis;
                if (s->isOrigin()) { // it went with its part
                    Mount m;
                    if (const auto why = originOf(*s->feature, before, m); !why.empty()) return why;
                    axis = m.frame.Axis();
                }
            } else if (name[0] == 'f') {
                const TopoDS_Face face = findFace(before, name.substr(2), picked[0]->near);
                if (face.IsNull()) return "The axis of this step does not exist any more.";
                const BRepAdaptor_Surface s(face);
                if (s.GetType() != GeomAbs_Cylinder) return "Select a straight line or a round face as the axis.";
                axis = s.Cylinder().Axis();
            } else {
                std::vector<TopoDS_Edge> e;
                if (const auto why = edgesOf(role, e); !why.empty()) return why;
                const BRepAdaptor_Curve c(e[0]);
                if (c.GetType() == GeomAbs_Line) axis = gp_Ax1(c.Value(c.FirstParameter()), c.Line().Direction());
                else if (c.GetType() == GeomAbs_Circle) axis = c.Circle().Axis();
                else return "Select a straight line as the axis.";
            }
            return {};
        };
        const std::string operation = f.value("operation", "join");
        const Combine how = combineOf(operation);
        if (f.kind == "new") return {};
        if (f.kind == "box") {
            const double l = number("length", 0.01, kMaxSize), w = number("width", 0.01, kMaxSize), h = number("height", 0.01, kMaxSize);
            if (!problem.empty()) return stop(problem);
            if (!before.empty()) return stop("This file already has a body.");
            return {baseBody(BRepPrimAPI_MakeBox(l, w, h).Shape(), step), {}};
        }
        if (out.isConstruction()) {
            if (const auto why = construct(f, before, count, axisOf, number, problem, out); !why.empty()) return stop(why);
            return {before, {}};
        }
        if (out.isAssembly()) return assemble(f, before, count, step, out);
        if (f.kind == "svg") {
            if (const auto e = placeSvg(f, before, count, out); !e.empty()) return stop(e);
            out.regions = std::make_shared<const std::vector<Region>>(findRegions(*out.sketch));
            return {before, {}};
        }
        if (f.kind == "sketch") {
            if (const auto e = locate(f, before, count, out); !e.empty()) return stop(e);
            Sketch s = f.sketch;
            // Does a later step use an area with this curve around it, or around a hole in it?
            const auto bounds = [&](int curve) {
                const int self = find(f.id);
                if (self < 0) return false;
                const auto& was = steps[size_t(self)]->regions;
                for (size_t k = size_t(self) + 1; k < steps.size(); ++k) for (const auto& i : steps[k]->feature->items) {
                    int of = 0;
                    std::string key;
                    if (i.name.empty() || i.name[0] != 'r' || !split(i.name, of, key) || of != f.id) continue;
                    std::istringstream in(key);
                    for (std::string one; std::getline(in, one, ',');) if (std::abs(std::atoi(one.c_str())) == curve) return true;
                    if (was) for (const auto& r : *was) if (r.key == key) for (const auto& h : r.holes) for (const auto& x : h) if (x.curve == curve) return true;
                }
                return false;
            };
            for (const auto& p : f.projections) {
                int id = p.id;
                if (!s.curve(id) && !s.point(id)) continue; // erased
                const TopoDS_Edge edge = findEdge(before, p.edge.name.substr(2), p.edge.near);
                const bool leaned = leanedOn(s, id);
                if (edge.IsNull() && !leaned && !bounds(id)) { s.erase({id}); continue; } // nothing misses it
                if (!edge.IsNull() && !leaned && s.curve(id)) { // it may have become another kind of curve, which then takes its place
                    if (lay(s, out.plane, edge, id)) continue;
                    s.erase({id});
                    int now = 0;
                    if (lay(s, out.plane, edge, now)) for (auto& c : s.curves) if (c.id == now) c.id = id;
                    continue;
                }
                if (edge.IsNull() || !lay(s, out.plane, edge, id)) return stop("An edge that this sketch follows does not exist any more.");
            }
            if (!f.projections.empty() && !s.solve()) return stop("The sketch does not fit the changed body.");
            if (const auto e = s.update(parameters); !e.empty()) return stop(e);
            if (!s.texts.empty()) s = s.full();
            out.regions = std::make_shared<const std::vector<Region>>(findRegions(s));
            out.sketch = std::make_shared<const Sketch>(std::move(s));
            return {before, {}};
        }
        std::vector<ProfileFace> faces;
        if (f.kind == "extrude" || f.kind == "revolve" || f.kind == "sweep" || f.kind == "loft")
            if (const auto e = profiles(f, before, count, f.kind == "loft", faces); !e.empty()) return stop(e);
        const std::string direction = f.value("direction", "one");
        // Copies of what a step made: the solid is made once and put at every place
        const auto done = [&](const std::function<Outcome(const Body&, Combine)>& make) -> Outcome {
            if (!again) return make(before, how);
            const Outcome one = make({}, Combine::Join);
            return one.ok() ? stamp(onto, one.body, again->places, how, step) : one;
        };
        if (again && f.kind == "extrude") { // its profiles go to the places, so that it can end somewhere else there
            std::vector<ProfileFace> all;
            for (size_t k = 0; k < again->places.size(); ++k) for (const auto& p : faces) all.push_back(profileAt(p, again->places[k], std::to_string(k + 2) + "."));
            faces = std::move(all);
        }
        if (f.kind == "extrude") {
            GProp_GProps middleOf;
            BRepGProp::SurfaceProperties(faces[0].face, middleOf);
            if (f.value("extent") == "until") {
                TopoDS_Face target;
                if (const auto why = untilOf(f, before, count, target); !why.empty()) return stop(why);
                return extrudeUntil(onto, faces, target, how, step);
            }
            if (f.value("extent") != "all") out.pulls = {gp_Ax1(middleOf.CentreOfMass(), faces[0].up)};
            if (f.value("extent") == "all") {
                const double far = reach(onto, faces);
                if (direction != "one") return extrude(onto, faces, -far, far, how, step);
                const Outcome up = extrude(onto, faces, 0, far, how, step); // the side where the body is
                return up.ok() ? up : extrude(onto, faces, -far, 0, how, step);
            }
            const double d = number("distance", -kMaxSize, kMaxSize), other = direction == "two" ? number("distance2", -kMaxSize, kMaxSize) : 0;
            const double taper = f.value("taper").empty() || f.value("wall", "0") != "0" ? 0 : number("taper", -80, 80);
            if (!problem.empty()) return stop(problem);
            return extrude(onto, faces, direction == "symmetric" ? -d / 2 : -other, direction == "symmetric" ? d / 2 : d, how, step, taper);
        }
        if (f.kind == "revolve") {
            const double a = number("angle", -360, 360);
            if (!problem.empty()) return stop(problem);
            gp_Ax1 axis;
            if (const auto why = axisOf("axis", axis); !why.empty()) return stop(why);
            return done([&](const Body& in, Combine as) { return revolve(in, faces, axis, direction == "symmetric" ? -a / 2 : 0, direction == "symmetric" ? a / 2 : a, as, step); });
        }
        if (f.kind == "sweep") {
            std::vector<TopoDS_Edge> path;
            if (const auto why = edgesOf("path", path); !why.empty()) return stop(why);
            if (const auto on = f.with("path"); f.value("chain", "1") == "1" && on.size() == 1 && on[0]->name[0] == 'c') {
                int id = 0;
                std::string rest;
                split(on[0]->name, id, rest);
                const Step& s = *steps[size_t(find(id))];
                for (const int c : chainOf(*s.sketch, std::atoi(rest.c_str()))) path.push_back(curveEdge(*s.sketch, *s.sketch->curve(c), s.plane));
            }
            return done([&](const Body& in, Combine as) { return sweepAlong(in, faces, path, as, step); });
        }
        if (f.kind == "loft") return done([&](const Body& in, Combine as) { return loft(in, faces, f.value("ruled") == "1", as, step); });
        if (f.kind == "shell") {
            const double t = number("thickness", 0.001, kMaxSize);
            if (!problem.empty()) return stop(problem);
            std::vector<TopoDS_Face> open;
            for (const Item* i : f.with("face")) {
                open.push_back(i->name[0] == 'f' ? findFace(before, i->name.substr(2), i->near) : TopoDS_Face());
                if (open.back().IsNull()) return stop(i->name[0] == 'f' ? "A face that this step used does not exist any more." : "Select faces, not edges.");
            }
            return shell(before, open, t, step);
        }
        const auto facesOf = [&](const char* role, std::vector<TopoDS_Face>& of) -> std::string {
            for (const Item* i : f.with(role)) {
                of.push_back(i->name[0] == 'f' ? findFace(before, i->name.substr(2), i->near) : TopoDS_Face());
                if (of.back().IsNull()) return i->name[0] == 'f' ? kNoFace : "Select a face of the body.";
            }
            return of.empty() ? "Select a face of the body." : "";
        };
        // Bodies are copied whole, or the steps that made the picked faces are done again at the places.
        const bool ofSteps = f.value("of") == "feature";
        const auto sources = [&](std::vector<size_t>& at) -> std::string {
            for (const Item* i : f.with("feature")) {
                const int k = i->name[0] == 'f' ? find(std::atoi(i->name.c_str() + 2)) : -1;
                if (k < 0 || size_t(k) >= count || !steps[size_t(k)]->stands()) return i->name[0] == 'f' ? "The step that this one repeats does not exist any more." : "Select a face of a hole or an extrusion.";
                static const char* const able[] = {"extrude", "revolve", "sweep", "loft", "hole"};
                if (std::none_of(std::begin(able), std::end(able), [&](const char* a) { return steps[size_t(k)]->feature->kind == a; })) return "Only an extrusion, a revolution, a sweep, a loft or a hole can be repeated. For anything else copy the body.";
                if (std::find(at.begin(), at.end(), size_t(k)) == at.end()) at.push_back(size_t(k));
            }
            std::sort(at.begin(), at.end());
            return at.empty() ? "Select a face of a hole or an extrusion." : "";
        };
        const auto redo = [&](const std::vector<size_t>& at, const std::vector<gp_Trsf>& places) -> Outcome {
            Outcome r{before, {}};
            for (const size_t k : at) {
                const Again next{r.body, places, step};
                Step one = compute(steps[k]->feature, k, &next);
                if (!one.error.empty()) return stop(one.error);
                r.body = one.body;
            }
            return r;
        };
        const auto holds = [&](const std::vector<TopoDS_Face>& of) { // is one of these parts grounded?
            const auto fixed = grounded(count);
            for (const auto& face : of) if (!fixed.empty()) for (const auto& k : bodiesAt(before, face)) if (std::find(fixed.begin(), fixed.end(), k) != fixed.end()) return true;
            return false;
        };
        const char* const kGrounded = "This part is grounded. Suppress its Ground step to move it.";
        if (f.kind == "combine") {
            std::vector<TopoDS_Face> target, tools;
            if (const auto why = facesOf("target", target); !why.empty()) return stop(f.with("target").empty() ? "Select the target body." : why);
            if (const auto why = facesOf("tool", tools); !why.empty()) return stop(f.with("tool").empty() ? "Select another body as the tool." : why);
            return combineBodies(before, target[0], tools, how == Combine::NewBody ? Combine::Join : how, f.value("keep") == "1", step);
        }
        if (f.kind == "split" || f.kind == "mirror") {
            std::vector<TopoDS_Face> of;
            std::vector<size_t> again;
            if (const auto why = ofSteps && f.kind == "mirror" ? sources(again) : facesOf("body", of); !why.empty()) return stop(why);
            const auto on = f.with("plane");
            gp_Ax3 plane;
            if (on.empty()) return stop("Select a plane, a flat face or a line of a sketch.");
            if (const auto why = planeOf(*on[0], before, count, plane); !why.empty()) return stop(why);
            const double offset = f.value("offset").empty() ? 0 : number("offset", -kMaxSize, kMaxSize);
            if (!problem.empty()) return stop(problem);
            plane.SetLocation(plane.Location().Translated(gp_Vec(plane.Direction()) * offset));
            if (f.kind == "split") return split(before, of, plane, step);
            gp_Trsf t;
            t.SetMirror(gp_Ax2(plane.Location(), plane.Direction()));
            if (ofSteps) return redo(again, {t});
            return repeat(before, of, {t}, how == Combine::Join, step);
        }
        if (f.kind == "rectangular" || f.kind == "circular") {
            std::vector<TopoDS_Face> of;
            std::vector<size_t> again;
            if (const auto why = ofSteps ? sources(again) : facesOf("body", of); !why.empty()) return stop(why);
            const auto quantity = [&](const char* key) {
                if (f.value(key).empty()) return 1;
                const double v = number(key, 1, kMostCopies);
                if (problem.empty() && std::abs(v - std::round(v)) > 1e-6) problem = "The quantity must be a whole number.";
                return problem.empty() ? int(std::lround(v)) : 1;
            };
            gp_Ax1 axis;
            if (const auto why = axisOf("axis", axis); !why.empty()) return stop(f.kind == "circular" || !f.with("axis").empty() ? why : "Select a direction.");
            const int n1 = quantity("count");
            std::vector<gp_Trsf> places;
            if (f.kind == "circular") {
                const double angle = number("angle", -360, 360);
                if (!problem.empty()) return stop(problem);
                if (n1 < 2) return stop("The quantity must be at least 2.");
                if (std::abs(angle) < 1e-6) return stop("The copies would be at the same place.");
                const double by = std::abs(angle) > 360 - 1e-6 ? angle / n1 : angle / (n1 - 1); // a full turn ends where it began
                for (int i = 1; i < n1; ++i) { gp_Trsf t; t.SetRotation(axis, by * i * kPi / 180); places.push_back(t); }
            } else {
                const int n2 = quantity("count2");
                double d1 = n1 > 1 ? number("distance", -kMaxSize, kMaxSize) : 0, d2 = n2 > 1 ? number("distance2", -kMaxSize, kMaxSize) : 0;
                if (!problem.empty()) return stop(problem);
                if (n1 * n2 < 2) return stop("The quantity must be at least 2.");
                if (n1 * n2 > kMostCopies) return stop(format("There can be up to %d bodies.", kMostCopies));
                if ((n1 > 1 && std::abs(d1) < 1e-6) || (n2 > 1 && std::abs(d2) < 1e-6)) return stop("The copies would be at the same place.");
                if (f.value("spacing") == "extent") { d1 /= std::max(1, n1 - 1); d2 /= std::max(1, n2 - 1); }
                gp_Dir way = axis.Direction(), other = way.IsParallel(gp::DZ(), 1e-6) ? gp::DX() : gp_Dir(gp_Vec(gp::DZ()).Crossed(gp_Vec(way))); // beside the first one
                if (!f.with("axis2").empty()) {
                    gp_Ax1 second;
                    if (const auto why = axisOf("axis2", second); !why.empty()) return stop(why);
                    other = second.Direction();
                    if (n1 > 1 && n2 > 1 && way.IsParallel(other, 1e-6)) return stop("The two directions must be different.");
                }
                const auto picked = f.with("feature");
                const gp_Pnt at = ofSteps ? picked[0]->near : middleOf(before, of); // where the arrows start
                out.pulls = {gp_Ax1(at, way), gp_Ax1(at, other)};
                for (int j = 0; j < n2; ++j) for (int i = 0; i < n1; ++i) if (i || j) { gp_Trsf t; t.SetTranslation(gp_Vec(way) * (d1 * i) + gp_Vec(other) * (d2 * j)); places.push_back(t); }
            }
            if (ofSteps) return redo(again, places);
            return repeat(before, of, places, how == Combine::Join, step);
        }
        if (f.kind == "insert") {
            const gp_Vec by(number("x", -kMaxSize, kMaxSize), number("y", -kMaxSize, kMaxSize), number("z", -kMaxSize, kMaxSize));
            const gp_Vec turn(number("turnx", -360, 360), number("turny", -360, 360), number("turnz", -360, 360));
            if (!problem.empty()) return stop(problem);
            if (!f.part || f.part->empty()) return stop("The inserted part is missing.");
            const gp_Pnt at = middleOf(f.part->shape);
            out.pulls = {gp_Ax1(at, gp::DX()), gp_Ax1(at, gp::DY()), gp_Ax1(at, gp::DZ())};
            return insertPart(before, *f.part, by, turn, step);
        }
        if (f.kind == "align") {
            const auto from = f.with("from"), to = f.with("to");
            if (from.empty()) return stop("Select a face or an edge of the part that moves.");
            if (to.empty()) return stop("Select where it should go.");
            const auto shapeAt = [&](const Item& i) { return i.name[0] == 'f' ? TopoDS_Shape(findFace(before, i.name.substr(2), i.near)) : i.name[0] == 'e' ? TopoDS_Shape(findEdge(before, i.name.substr(2), i.near)) : TopoDS_Shape(); };
            const char* const wrong = "Select a flat or round face, or a straight or round edge.";
            Seat a, b;
            const TopoDS_Shape own = shapeAt(*from[0]), other = shapeAt(*to[0]);
            if (own.IsNull()) return stop(from[0]->name[0] == 'f' || from[0]->name[0] == 'e' ? "A face or an edge that this step used does not exist any more." : wrong);
            if (!seatOn(before, own, a)) return stop(wrong);
            const char kind = to[0]->name[0];
            if (kind == 'f' || kind == 'e') {
                if (other.IsNull()) return stop("A face or an edge that this step used does not exist any more.");
                if (!seatOn(before, other, b)) return stop(wrong);
            } else if (kind == 'p' || kind == 'w') {
                gp_Ax3 plane;
                if (const auto why = planeOf(*to[0], before, count, plane); !why.empty()) return stop(why);
                b = {plane.Location(), plane.Direction(), false, true};
            } else {
                gp_Ax1 axis;
                if (const auto why = axisOf("to", axis); !why.empty()) return stop(why);
                b = {axis.Location(), axis.Direction(), true, false};
            }
            std::vector<TopoDS_Face> moving;
            if (const auto why = facesOf("body", moving); !why.empty()) return stop(why);
            if (holds(moving)) return stop(kGrounded);
            if (!other.IsNull()) {
                const auto still = bodiesAt(before, other);
                for (const auto& face : moving) for (const auto& k : bodiesAt(before, face)) if (std::find(still.begin(), still.end(), k) != still.end()) return stop("Both places are on the same part. Select a place on another one.");
            }
            Fit fit;
            fit.touch = f.value("fit") == "touch";
            fit.flip = f.value("flip") == "1";
            fit.offset = number("offset", -kMaxSize, kMaxSize);
            fit.angle = number("angle", -360, 360);
            if (!problem.empty()) return stop(problem);
            out.pulls = {gp_Ax1(b.at, b.up)};
            return align(before, moving, a, b, fit, step);
        }
        if (f.kind == "move" || f.kind == "thread") {
            std::vector<TopoDS_Face> of;
            if (const auto why = facesOf(f.kind == "move" ? "body" : "face", of); !why.empty()) return stop(why);
            if (f.kind == "move") {
                const gp_Vec by(number("x", -kMaxSize, kMaxSize), number("y", -kMaxSize, kMaxSize), number("z", -kMaxSize, kMaxSize));
                const gp_Vec turn(number("turnx", -360, 360), number("turny", -360, 360), number("turnz", -360, 360));
                if (!problem.empty()) return stop(problem);
                if (f.value("copy") != "1" && holds(of)) return stop(kGrounded);
                const gp_Pnt at = middleOf(before, of); // the view adds the distances, so that the arrows follow at once
                out.pulls = {gp_Ax1(at, gp::DX()), gp_Ax1(at, gp::DY()), gp_Ax1(at, gp::DZ())};
                return move(before, of, by, turn, f.value("copy") == "1", step);
            }
            ThreadSpec t;
            t.nominal = std::atof(f.value("size", "0").c_str());
            t.fine = f.value("pitch") == "fine";
            t.pitch = std::atof(f.value("pitch", "0").c_str()); // otherwise a number; "0" is the coarse one
            if (f.value("pitch") == "own") t.pitch = number("rise", 0.1, 100);
            if (f.value("pitch") == "turns") t.turns = number("turns", 1, 200);
            if (f.value("groove") == "own") t.groove = number("groovewidth", 0.05, 100);
            t.left = f.value("hand") == "left";
            t.otherEnd = f.value("start") == "1";
            t.gap = number("gap", 0, 2);
            if (f.value("extent") == "part") { t.length = number("length", 0.01, kMaxSize); t.offset = number("offset", 0, kMaxSize); }
            if (!problem.empty()) return stop(problem);
            return thread(before, {of[0]}, t, step, called);
        }
        if (f.kind == "hole") {
            const std::string type = f.value("type", "simple"), fit = f.value("fit", "normal");
            const ScrewSize* size = screwSize(std::atof(f.value("size").c_str()));
            if (!size) return stop("This step was made by a newer version.");
            const double x = number("x", -kMaxSize, kMaxSize), y = number("y", -kMaxSize, kMaxSize);
            const bool all = f.value("extent", "all") == "all";
            HoleShape h;
            h.length = all ? 2 * reach(onto, {}) : number("depth", 0.1, kMaxSize);
            if (!problem.empty()) return stop(problem);
            if (before.empty()) return stop("There is no body yet.");
            h.tip = !all;
            h.radius = (type == "tap" ? size->drill : fit == "close" ? size->close : fit == "loose" ? size->loose : size->normal) / 2;
            if (type == "bore") { h.head = size->bore / 2; h.sunk = size->sunk; }
            if (type == "sink") h.head = size->sink / 2;
            std::vector<gp_Ax1> at;
            if (const auto why = holesAt(f, before, count, x, y, at, out.pulls); !why.empty()) return stop(why);
            if (again) {
                std::vector<gp_Ax1> there;
                for (const auto& t : again->places) for (const auto& a : at) there.push_back(a.Transformed(t));
                at = std::move(there);
            }
            called = format("M%g", size->nominal);
            const auto threads = [&](Outcome made, bool bored) -> Outcome {
                if (!made.ok()) return made;
                std::vector<TopoDS_Face> round; // one wall for every wall of the body that a hole goes through
                TopTools_IndexedMapOfShape faces;
                TopExp::MapShapes(made.body.shape, TopAbs_FACE, faces);
                for (int i = 1; i <= faces.Extent(); ++i) if (const std::string& n = made.body.names[size_t(i - 1)]; n.compare(0, step.size() + 2, step + ":h") == 0 && n.find("wall") != std::string::npos) round.push_back(TopoDS::Face(faces(i)));
                ThreadSpec t;
                t.nominal = size->nominal;
                t.bored = bored;
                std::string text;
                return thread(made.body, round, t, step, text);
            };
            const bool tapped = type == "tap" && f.value("thread", "1") == "1";
            if (tapped && all) { // straight through: at once as wide as the thread needs it
                HoleShape wide = h;
                wide.radius = threadBore(size->nominal);
                if (Outcome quick = threads(drill(onto, at, wide, step), true); quick.ok()) return quick;
            }
            Outcome made = drill(onto, at, h, step);
            return tapped ? threads(std::move(made), false) : made;
        }
        if (f.kind == "draft") {
            std::vector<TopoDS_Face> of;
            if (const auto why = facesOf("face", of); !why.empty()) return stop(why);
            const auto on = f.with("plane");
            gp_Ax3 plane;
            if (on.empty()) return stop("Select a plane or a flat face.");
            if (const auto why = planeOf(*on[0], before, count, plane); !why.empty()) return stop(why);
            const double angle = number("angle", -80, 80);
            if (!problem.empty()) return stop(problem);
            // Away from a face the body lies behind it, so it gets narrower to the inside.
            const gp_Dir pull = (on[0]->name[0] == 'f') != (f.value("flip") == "1") ? plane.Direction().Reversed() : plane.Direction();
            return draft(before, of, gp_Pln(plane), pull, angle, step);
        }
        if (f.kind == "rib") {
            const auto on = f.with("line");
            int id = 0;
            std::string rest;
            if (on.empty() || on[0]->name[0] != 'c' || !split(on[0]->name, id, rest)) return stop("Select a line of a sketch.");
            std::vector<TopoDS_Edge> line;
            if (const auto why = edgesOf("line", line); !why.empty()) return stop(why);
            const Step& s = *steps[size_t(find(id))];
            if (on.size() == 1) for (const int c : chainOf(*s.sketch, std::atoi(rest.c_str()))) line.push_back(curveEdge(*s.sketch, *s.sketch->curve(c), s.plane));
            const double t = number("thickness", 0.01, kMaxSize);
            if (!problem.empty()) return stop(problem);
            const std::string where = f.value("side", "mid");
            const auto to = [&](bool other) { return rib(before, line, s.plane.Direction(), where == "mid" ? -t / 2 : where == "one" ? 0 : -t, where == "mid" ? t / 2 : where == "one" ? t : 0, other, step); };
            if (f.value("flip") == "1") return to(true);
            Outcome first = to(false);
            if (first.ok()) return first;
            Outcome second = to(true); // the middle of a long part can lie above the line
            return second.ok() ? second : first;
        }
        if (f.kind == "fillet" || f.kind == "chamfer") {
            const char* key = f.kind == "fillet" ? "radius" : "distance";
            const double r = number(key, 0, kMaxSize);
            if (!problem.empty()) return stop(problem);
            std::vector<TopoDS_Edge> edges;
            if (const auto why = edgesOf("edge", edges); !why.empty()) return stop(why);
            return f.kind == "fillet" ? fillet(before, edges, r, step) : chamfer(before, edges, r, step);
        }
        return stop("This step was made by a newer version.");
    };
    out.body = count ? steps[count - 1]->body : Body();
    if (!f.suppressed || again) {
        Outcome r;
        try { r = run(); } catch (const Standard_Failure&) { r.error = "The geometry kernel could not do this."; }
        if (again) { out.body = r.body; out.error = r.error; return out; }
        if (r.ok()) out.body = together(r.body, apart);
        else { out.error = r.error; out.sketch = nullptr; out.regions = nullptr; out.together.clear(); out.marked.clear(); }
    } else for (const auto& [k, v] : f.values) n[k] = parameters.value(v).number;
    out.label = label(f, n);
    if (!called.empty()) out.label += " " + called;
    out.bodies = count && out.body.shape.IsSame(steps[count - 1]->body.shape) ? steps[count - 1]->bodies : solidsOf(out.body);
    return out;
}

std::vector<double> Model::numbers(const Feature& f) const {
    std::vector<double> n;
    const auto add = [&](const std::string& t) { const Value v = parameters.value(t); n.push_back(v.ok() ? v.number : -1e300); };
    for (const char* k : kExpressions) if (const auto v = f.values.find(k); v != f.values.end()) add(v->second);
    for (const auto& r : f.sketch.rules) if (!r.text.empty()) add(r.text);
    for (const auto& t : f.sketch.texts) { add(t.height); add(t.angle); }
    return n;
}

void Model::computeFrom(size_t first, bool changed) {
    for (size_t i = first; i < steps.size(); ++i) {
        const Step& old = *steps[i];
        if (old.feature->kind == "body") continue; // its shape came from a file
        if (!changed && old.numbers == numbers(*old.feature)) continue;
        auto next = std::make_shared<const Step>(compute(old.feature, i));
        changed = changed || !next->body.shape.IsSame(old.body.shape) || next->isSketch() || next->isConstruction() || next->isAssembly();
        steps[i] = next;
    }
    relabel();
}
void Model::relabel() {
    for (auto& s : steps) if ((s->isSketch() && !s->isSvg()) || s->isConstruction() || s->isJoint()) {
        std::string l = label(*s->feature, {});
        if (l == s->label) continue;
        auto next = std::make_shared<Step>(*s);
        next->label = std::move(l);
        s = std::move(next);
    }
}

void Model::restore() {
    for (size_t i = 0; i < steps.size(); ++i) {
        auto s = std::make_shared<Step>(*steps[i]);
        s->numbers = numbers(*s->feature);
        s->bodies = i && s->body.shape.IsSame(steps[i - 1]->body.shape) ? steps[i - 1]->bodies : solidsOf(s->body);
        if (s->isConstruction()) {
            const Step now = compute(s->feature, i);
            s->plane = now.plane;
            s->axis = now.axis;
            s->wide = now.wide;
            s->high = now.high;
            s->alpha = now.alpha;
            s->error = now.error;
        }
        if (s->isAssembly()) {
            const Step now = compute(s->feature, i);
            s->together = now.together;
            s->marked = now.marked;
            s->pose = now.pose;
            s->error = now.error;
        }
        if (s->isSketch()) {
            const Step now = compute(s->feature, i);
            s->plane = now.plane;
            s->sketch = now.sketch;
            s->regions = now.regions;
            s->error = now.error;
        }
        steps[i] = s;
    }
}

void Model::rename(const std::string& from, const std::string& to) {
    for (auto& p : parameters.items) replaceWord(p.text, from, to);
    for (auto& s : steps) {
        auto f = std::make_shared<Feature>(*s->feature);
        bool any = false;
        for (const char* k : kExpressions) if (const auto v = f->values.find(k); v != f->values.end()) any = replaceWord(v->second, from, to) || any;
        const auto within = [&](Sketch& k) {
            bool found = false;
            for (auto& r : k.rules) found = replaceWord(r.text, from, to) || found;
            for (auto& t : k.texts) for (auto* e : {&t.height, &t.angle}) found = replaceWord(*e, from, to) || found;
            return found;
        };
        any = within(f->sketch) || any;
        if (!any) continue;
        auto next = std::make_shared<Step>(*s);
        if (s->sketch) { auto k = std::make_shared<Sketch>(*s->sketch); within(*k); next->sketch = k; }
        next->feature = f;
        s = next;
    }
}
bool Model::mentions(const std::string& name) const {
    const auto in = [&](std::string t) { return replaceWord(t, name, name); };
    if (std::any_of(parameters.items.begin(), parameters.items.end(), [&](const Parameter& p) { return in(p.text); })) return true;
    return std::any_of(steps.begin(), steps.end(), [&](const StepPtr& s) {
        const Feature& f = *s->feature;
        return std::any_of(std::begin(kExpressions), std::end(kExpressions), [&](const char* k) { return in(f.value(k)); }) ||
               std::any_of(f.sketch.rules.begin(), f.sketch.rules.end(), [&](const SketchRule& r) { return in(r.text); }) ||
               std::any_of(f.sketch.texts.begin(), f.sketch.texts.end(), [&](const SketchText& t) { return in(t.height) || in(t.angle); });
    });
}

} // namespace tabcad
