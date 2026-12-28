#include "Triangles.h"
#include "Delabella.h"
#include <BRepMesh_Context.hxx>
#include <BRepMesh_DataStructureOfDelaun.hxx> // before the templates that need them
#include <BRepMesh_Delaun.hxx>
#include <BRepMesh_CustomDelaunayBaseMeshAlgo.hxx>
#include <BRepMesh_DefaultRangeSplitter.hxx>
#include <BRepMesh_DelaunayBaseMeshAlgo.hxx>
#include <BRepMesh_DelaunayDeflectionControlMeshAlgo.hxx>
#include <BRepMesh_DelaunayNodeInsertionMeshAlgo.hxx>
#include <BRepMesh_ExtrusionRangeSplitter.hxx>
#include <BRepMesh_FaceDiscret.hxx>
#include <BRepMesh_IncrementalMesh.hxx>
#include <BRepMesh_MeshAlgoFactory.hxx>
#include <BRepMesh_ModelPostProcessor.hxx>
#include <BRepMesh_NURBSRangeSplitter.hxx>
#include <BRepMesh_SphereRangeSplitter.hxx>
#include <BRepMesh_TorusRangeSplitter.hxx>
#include <BRep_Builder.hxx>
#include <BRep_Tool.hxx>
#include <IMeshData_Curve.hxx>
#include <IMeshData_Edge.hxx>
#include <IMeshData_Model.hxx>
#include <IMeshData_Wire.hxx>
#include <Poly_PolygonOnTriangulation.hxx>
#include <Poly_Triangulation.hxx>
#include <Poly_TriangulationParameters.hxx>
#include <TColStd_HArray1OfReal.hxx>
#include <TopExp.hxx>
#include <TopTools_IndexedMapOfShape.hxx>
#include <TopoDS.hxx>
#include <TopoDS_Face.hxx>
#include <algorithm>
#include <cmath>
#include <list>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace tabcad {
namespace {
// The kernel sorts the circles around the triangles into a grid. Its own grid is so fine that one circle lies in
// hundreds of cells, and filling them takes most of the time. A coarse one gives the same triangles.
using Cells = std::pair<Standard_Integer, Standard_Integer>;
template <class Splitter> class Free : public BRepMesh_DelaunayDeflectionControlMeshAlgo<Splitter, BRepMesh_CustomDelaunayBaseMeshAlgo<BRepMesh_DelaunayBaseMeshAlgo>> {
    using Base = BRepMesh_DelaunayDeflectionControlMeshAlgo<Splitter, BRepMesh_CustomDelaunayBaseMeshAlgo<BRepMesh_DelaunayBaseMeshAlgo>>;
protected:
    Cells getCellsCount(const Standard_Integer nodes) override {
        const Cells c = Base::getCellsCount(nodes);
        return {std::max(1, c.first / 5), std::max(1, c.second / 5)};
    }
};
template <class Splitter> class Curved : public IMeshTools_MeshAlgo {
    class All : public BRepMesh_DelaunayDeflectionControlMeshAlgo<Splitter, Delabella> {
        using Base = BRepMesh_DelaunayDeflectionControlMeshAlgo<Splitter, Delabella>;
    public:
        All() { this->SetPreProcessSurfaceNodes(Standard_True); }
    protected:
        Cells getCellsCount(const Standard_Integer nodes) override { const Cells c = Base::getCellsCount(nodes); return {std::max(1, c.first / 5), std::max(1, c.second / 5)}; }
    };
public:
    void Perform(const IMeshData::IFaceHandle& face, const IMeshTools_Parameters& how, const Message_ProgressRange& range) override {
        All().Perform(face, how, range);
        if (!face->IsSet(IMeshData_Failure)) return;
        face->UnsetStatus(IMeshData_Failure);
        Free<Splitter>().Perform(face, how, range);
    }
};
class Few : public BRepMesh_DelaunayNodeInsertionMeshAlgo<BRepMesh_DefaultRangeSplitter, BRepMesh_DelaunayBaseMeshAlgo> {
protected:
    Cells getCellsCount(const Standard_Integer nodes) override { const int n = std::max(1, int(std::sqrt(nodes) / 10)); return {n, n}; }
};
// With many points this one is far quicker.
class Many : public BRepMesh_DelaunayNodeInsertionMeshAlgo<BRepMesh_DefaultRangeSplitter, Delabella> {
protected:
    Cells getCellsCount(const Standard_Integer nodes) override { const int n = std::max(1, int(std::sqrt(nodes) / 10)); return {n, n}; }
};
// A round face gets all its points at once instead of one after the other.
template <class Splitter> class Round : public IMeshTools_MeshAlgo {
    class All : public BRepMesh_DelaunayNodeInsertionMeshAlgo<Splitter, Delabella> {
    public:
        All() { this->SetPreProcessSurfaceNodes(Standard_True); }
    protected:
        Cells getCellsCount(const Standard_Integer nodes) override { const int n = std::max(1, int(std::sqrt(nodes) / 10)); return {n, n}; }
    };
    Handle(IMeshTools_MeshAlgo) m_usual;
public:
    explicit Round(const Handle(IMeshTools_MeshAlgo)& usual) : m_usual(usual) {}
    void Perform(const IMeshData::IFaceHandle& face, const IMeshTools_Parameters& how, const Message_ProgressRange& range) override {
        All().Perform(face, how, range);
        if (!face->IsSet(IMeshData_Failure)) return;
        face->UnsetStatus(IMeshData_Failure);
        m_usual->Perform(face, how, range);
    }
};
class Flat : public IMeshTools_MeshAlgo {
public:
    void Perform(const IMeshData::IFaceHandle& face, const IMeshTools_Parameters& how, const Message_ProgressRange& range) override {
        int points = 0;
        for (int w = 0; w < face->WiresNb(); ++w) for (int e = 0; e < face->GetWire(w)->EdgesNb(); ++e) points += face->GetWire(w)->GetEdge(e)->GetCurve()->ParametersNb();
        if (points > 60) {
            Many().Perform(face, how, range);
            if (!face->IsSet(IMeshData_Failure)) return;
            face->UnsetStatus(IMeshData_Failure);
        }
        Few().Perform(face, how, range);
    }
};
// A wall that goes straight up from a curve needs no points between its borders, which decide how close it is to the
// curve. Only where a hole makes long triangles are points added, so it may be off a little more than its borders.
class Straight : public BRepMesh_ExtrusionRangeSplitter {
public:
    Handle(IMeshData::ListOfPnt2d) GenerateSurfaceNodes(const IMeshTools_Parameters&) const override { return {}; }
};
class Wall : public Free<Straight> {
public:
    void Perform(const IMeshData::IFaceHandle& face, const IMeshTools_Parameters& how, const Message_ProgressRange& range) override {
        face->SetDeflection(3 * face->GetDeflection());
        Free<Straight>::Perform(face, how, range);
    }
};
class Factory : public BRepMesh_MeshAlgoFactory {
public:
    Handle(IMeshTools_MeshAlgo) GetAlgo(const GeomAbs_SurfaceType type, const IMeshTools_Parameters& how) const override {
        if (type == GeomAbs_Plane) return new Flat;
        if (type == GeomAbs_SurfaceOfExtrusion) return new Wall;
        if (type == GeomAbs_BSplineSurface) return new Curved<BRepMesh_NURBSRangeSplitter>;
        const Handle(IMeshTools_MeshAlgo) usual = BRepMesh_MeshAlgoFactory::GetAlgo(type, how);
        if (type == GeomAbs_Torus) return new Round<BRepMesh_TorusRangeSplitter>(usual);
        if (type == GeomAbs_Sphere) return new Round<BRepMesh_SphereRangeSplitter>(usual);
        return usual;
    }
};

// In the end the kernel measures how far the triangles are from each face. Cuts::keep writes what was asked for in its
// place, so the kernel gets to see only the edges here.
class OnlyEdges : public IMeshData_Model {
    Handle(IMeshData_Model) m_all;
public:
    explicit OnlyEdges(const Handle(IMeshData_Model)& all) : IMeshData_Model(all->GetShape()), m_all(all) {}
    Standard_Real GetMaxSize() const override { return m_all->GetMaxSize(); }
    Standard_Integer FacesNb() const override { return 0; }
    const IMeshData::IFaceHandle& AddFace(const TopoDS_Face& f) override { return m_all->AddFace(f); }
    const IMeshData::IFaceHandle& GetFace(const Standard_Integer i) const override { return m_all->GetFace(i); }
    Standard_Integer EdgesNb() const override { return m_all->EdgesNb(); }
    const IMeshData::IEdgeHandle& AddEdge(const TopoDS_Edge& e) override { return m_all->AddEdge(e); }
    const IMeshData::IEdgeHandle& GetEdge(const Standard_Integer i) const override { return m_all->GetEdge(i); }
};
class Finish : public BRepMesh_ModelPostProcessor {
protected:
    Standard_Boolean performInternal(const Handle(IMeshData_Model)& model, const IMeshTools_Parameters& how, const Message_ProgressRange& range) override {
        return !model.IsNull() && BRepMesh_ModelPostProcessor::performInternal(new OnlyEdges(model), how, range);
    }
};

// The triangles of the faces that were seen last. A command changes only a few faces, and the others get theirs back.
struct Line { Handle(Poly_PolygonOnTriangulation) one, two; }; // of an edge on that face; a seam has two
struct Cut { TopoDS_Face face; double deflection, angle; Handle(Poly_Triangulation) triangles; std::vector<Line> lines; };
class Cuts {
public:
    void lay(const TopTools_IndexedMapOfShape& faces, double deflection, double angle) {
        const std::lock_guard<std::mutex> lock(m_lock);
        BRep_Builder builder;
        std::unordered_map<const void*, Handle(Poly_PolygonOnTriangulation)> beside; // faces have to meet in the same points
        for (int i = 1; i <= faces.Extent(); ++i) {
            const TopoDS_Face& face = TopoDS::Face(faces(i));
            const auto at = m_at.find(face.TShape().get());
            if (at == m_at.end()) continue;
            const auto k = at->second;
            if (k->deflection != deflection || k->angle != angle) continue;
            TopTools_IndexedMapOfShape edges;
            TopExp::MapShapes(face, TopAbs_EDGE, edges);
            if (size_t(edges.Extent()) != k->lines.size()) continue;
            bool fits = true;
            for (int e = 1; e <= edges.Extent() && fits; ++e) if (const auto b = beside.find(edges(e).TShape().get()); b != beside.end()) fits = same(b->second, k->lines[size_t(e - 1)].one);
            if (!fits) continue;
            const TopLoc_Location& where = face.Location();
            builder.UpdateFace(face, k->triangles);
            for (int e = 1; e <= edges.Extent(); ++e) {
                const Line& l = k->lines[size_t(e - 1)];
                if (l.one.IsNull()) continue;
                const TopoDS_Edge edge = TopoDS::Edge(edges(e).Oriented(TopAbs_FORWARD));
                if (l.two.IsNull()) builder.UpdateEdge(edge, l.one, k->triangles, where); else builder.UpdateEdge(edge, l.one, l.two, k->triangles, where);
                beside.emplace(edge.TShape().get(), l.one);
            }
            m_all.splice(m_all.begin(), m_all, k);
        }
    }
    void keep(const TopTools_IndexedMapOfShape& faces, double deflection, double angle) {
        const std::lock_guard<std::mutex> lock(m_lock);
        for (int i = 1; i <= faces.Extent(); ++i) {
            const TopoDS_Face& face = TopoDS::Face(faces(i));
            TopLoc_Location where;
            const Handle(Poly_Triangulation) t = BRep_Tool::Triangulation(face, where);
            if (t.IsNull()) continue;
            const auto at = m_at.find(face.TShape().get());
            if (at != m_at.end()) {
                if (at->second->triangles == t) continue;
                forget(at->second);
            }
            t->Deflection(deflection); // what was asked for, so that it is not made again
            t->Parameters(new Poly_TriangulationParameters(deflection, angle));
            Cut c{TopoDS::Face(face.Located(TopLoc_Location())), deflection, angle, t, {}};
            TopTools_IndexedMapOfShape edges;
            TopExp::MapShapes(face, TopAbs_EDGE, edges);
            for (int e = 1; e <= edges.Extent(); ++e) {
                const TopoDS_Edge there = TopoDS::Edge(edges(e).Oriented(TopAbs_FORWARD)), back = TopoDS::Edge(there.Reversed());
                Line l{BRep_Tool::PolygonOnTriangulation(there, t, where), BRep_Tool::PolygonOnTriangulation(back, t, where)};
                if (l.two == l.one) l.two.Nullify();
                c.lines.push_back(l);
            }
            m_nodes += t->NbNodes() + 50;
            m_all.push_front(std::move(c));
            m_at[face.TShape().get()] = m_all.begin();
        }
        while (m_nodes > kMost && m_all.size() > 1) forget(std::prev(m_all.end()));
    }
private:
    static constexpr int kMost = 400000; // corners, about 25 MB
    using At = std::list<Cut>::iterator;
    static bool same(const Handle(Poly_PolygonOnTriangulation)& a, const Handle(Poly_PolygonOnTriangulation)& b) {
        if (a.IsNull() || b.IsNull() || a->NbNodes() != b->NbNodes() || a->HasParameters() != b->HasParameters()) return a == b;
        if (a->HasParameters()) for (int i = 1; i <= a->NbNodes(); ++i) if (std::abs(a->Parameter(i) - b->Parameter(i)) > 1e-9) return false;
        return true;
    }
    void forget(At k) { m_nodes -= k->triangles->NbNodes() + 50; m_at.erase(k->face.TShape().get()); m_all.erase(k); }
    std::mutex m_lock;
    std::list<Cut> m_all; // the last used one is the first
    std::unordered_map<const void*, At> m_at;
    int m_nodes = 0;
};
Cuts& cuts() { static Cuts c; return c; }
} // namespace

void triangulate(const TopoDS_Shape& shape, double deflection, double angle) {
    TopTools_IndexedMapOfShape faces;
    TopExp::MapShapes(shape, TopAbs_FACE, faces);
    cuts().lay(faces, deflection, angle);
    Handle(IMeshTools_Context) context = new BRepMesh_Context;
    context->SetFaceDiscret(new BRepMesh_FaceDiscret(new Factory));
    context->SetPostProcessor(new Finish);
    BRepMesh_IncrementalMesh mesh;
    mesh.SetShape(shape);
    mesh.ChangeParameters().Deflection = deflection;
    mesh.ChangeParameters().Angle = angle;
    mesh.ChangeParameters().InParallel = Standard_True;
    mesh.Perform(context);
    cuts().keep(faces, deflection, angle);
}
} // namespace tabcad
