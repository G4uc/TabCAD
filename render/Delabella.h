#pragma once
#include <BRepMesh_CustomBaseMeshAlgo.hxx>

namespace tabcad {
// BRepMesh_DelabellaBaseMeshAlgo of the kernel, quick on Android as well
class Delabella : public BRepMesh_CustomBaseMeshAlgo {
protected:
    void buildBaseTriangulation() override;
};
}
