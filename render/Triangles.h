#pragma once
#include <TopoDS_Shape.hxx>

namespace tabcad {
// Cuts the faces of a shape into triangles, which are kept in the shape: what BRepMesh_IncrementalMesh does, only faster.
void triangulate(const TopoDS_Shape& shape, double deflection, double angle);
} // namespace tabcad
