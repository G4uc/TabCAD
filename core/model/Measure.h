#pragma once
#include <TopoDS_Shape.hxx>
#include <gp_Pnt.hxx>
#include <gp_Vec.hxx>
#include <string>
#include <utility>
#include <vector>

namespace tabcad {

struct Measured {
    std::vector<std::pair<std::string, std::string>> rows; // a label with its value; a title has no value
    struct Line {
        gp_Pnt first, second;
        std::string value;
        gp_Vec from, side;  // an angle with its corner in `first`: the way of one arm, and across it towards the other one; both 1 long
        double turn = 0;    // so far, in radians; 0 when it is no such angle
        double reach = 0;   // how long the arms are
    };
    std::vector<Line> lines; // between two items, to be drawn; the first one is the distance
    std::vector<Line> ways; // between two items along X, Y and Z, one after the other, as "X 20 mm"; empty when it runs along one of them
    std::vector<Line> sizes; // the same for the sizes of an item; both ends are one point where only the value is written
};
// Construction planes and axes reach so far to both sides, and have no size of their own
constexpr double kEndless = 100000; // mm
// Sizes of one face, edge or point, and with two of them also what is between them. With more only the sums.
Measured measure(const std::vector<TopoDS_Shape>& items);
// Only what is written on the part: the sizes of each item, the angles of edges that meet, and what is between two items
Measured sizesOn(const std::vector<TopoDS_Shape>& items);

} // namespace tabcad
