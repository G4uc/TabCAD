#include "Triangles.h"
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
#include <BRepMesh_NURBSRangeSplitter.hxx>
#include <algorithm>
#include <cmath>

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
class Flat : public BRepMesh_DelaunayNodeInsertionMeshAlgo<BRepMesh_DefaultRangeSplitter, BRepMesh_DelaunayBaseMeshAlgo> {
protected:
    Cells getCellsCount(const Standard_Integer nodes) override { const int n = std::max(1, int(std::sqrt(nodes) / 10)); return {n, n}; }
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
        if (type == GeomAbs_BSplineSurface) return new Free<BRepMesh_NURBSRangeSplitter>;
        return BRepMesh_MeshAlgoFactory::GetAlgo(type, how);
    }
};
} // namespace

void triangulate(const TopoDS_Shape& shape, double deflection, double angle) {
    Handle(IMeshTools_Context) context = new BRepMesh_Context;
    context->SetFaceDiscret(new BRepMesh_FaceDiscret(new Factory));
    BRepMesh_IncrementalMesh mesh;
    mesh.SetShape(shape);
    mesh.ChangeParameters().Deflection = deflection;
    mesh.ChangeParameters().Angle = angle;
    mesh.ChangeParameters().InParallel = Standard_True;
    mesh.Perform(context);
}
} // namespace tabcad
