#pragma once
#include <TopoDS_Edge.hxx>
#include <TopoDS_Face.hxx>
#include <TopoDS_Shape.hxx>
#include <utility>
#include <vector>

namespace tabcad {
// Volume and soundness of a shape. What was found out about a face is kept, so that after a command only the faces that
// it changed are looked at again.
double volumeOf(const TopoDS_Shape& shape);
bool wellFormed(const TopoDS_Shape& shape);

// While it lives, the edges of flat faces with many outlines have their lines on them, which the kernel would work out again and again.
class FlatLines {
public:
    explicit FlatLines(const TopoDS_Shape& shape);
    ~FlatLines();
private:
    std::vector<std::pair<TopoDS_Edge, TopoDS_Face>> m_made;
};
} // namespace tabcad
