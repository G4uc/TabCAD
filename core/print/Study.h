#pragma once
#include "render/Mesh.h"
#include <array>
#include <memory>
#include <string>
#include <vector>

// What a printed part bears, how it bends, and how it should lie on the plate.
//
// The part becomes a grid of boxes, each as stiff as the walls and the infill in it, and the forces in this grid are worked out
// (linear statics, boxes with 8 corners and incompatible modes). How the part lies does not change that, only how much of it the
// layers bear: so all orientations are compared from one calculation. It is an estimate; real prints differ.
namespace tabcad {

struct PrintMaterial { const char* key; double stiff, along, across, weight; }; // MPa, the strength in a layer and between layers in MPa, g/cm³
struct PrintInfill { const char* key; double share, peak; };                    // how much of ρ·E a thin infill keeps, and how uneven the forces are in it
const std::vector<PrintMaterial>& printMaterials();
const std::vector<PrintInfill>& printInfills();

struct PrintSetup {
    int material = 0, infill = 0, walls = 3;
    double layer = 0.2, density = 0.2, line = 0.42; // mm, 0..1, mm
    std::vector<std::uint32_t> fixed, loaded;       // faces; none = the lowest and the highest ones
    double force = 50, way[3] = {0, 0, -1};         // N, and where it pushes
};

struct PrintWay { // one orientation
    std::array<double, 9> turn; // rows: where the axes of the part go; the last row is the build direction in the part
    int side = -1;              // of the six sides of the part the one that is below: 0 bottom, 1 top, 2 front, 3 back, 4 left, 5 right; -1: another face
    double support = 0;         // cm³ of supports with the air in them
    double contact = 0, high = 0; // mm² on the plate, mm
    double holds = 0;           // N until something gives
    double score = 0;           // 0..1
};

enum class PrintShow { Plain, Stress, Weak, Bend };

class PrintStudy {
public:
    explicit PrintStudy(std::shared_ptr<const Mesh> mesh);
    ~PrintStudy();
    // An empty text, or why it cannot be worked out. Only what the changes need is done again.
    std::string solve(const PrintSetup& setup);
    const std::vector<PrintWay>& ways() const { return m_ways; } // the best first
    double bend() const { return m_bend; }                       // mm, of the place that moves most
    double grams() const { return m_grams; }
    double supportGrams(const PrintWay& w) const;
    int boxes() const;
    int rounds() const { return m_rounds; } // of the solver
    // The part as it lies in this orientation, in the middle of the plate; its triangles and edges keep their ids
    std::shared_ptr<const Mesh> lying(const PrintWay& way) const;
    // The same to look at: with colours, supports and layers
    std::shared_ptr<const Mesh> picture(const PrintWay& way, PrintShow show, bool supports, bool layers) const;
    double stressAt(const double p[3]) const; // MPa (von Mises) in the material there; for the tests
private:
    struct Grid;
    void findWays();
    void judge();
    std::vector<float> load(const PrintWay& way) const; // for every node, 1 = it gives
    void columns(const PrintWay& way, double cell, int& nx, int& ny, double low[3], std::vector<std::vector<std::pair<float, bool>>>& out) const;
    double shiftOf(const PrintWay& way, double shift[3]) const;
    std::shared_ptr<const Mesh> m_mesh;
    std::unique_ptr<Grid> m_grid;
    PrintSetup m_setup;
    std::vector<PrintWay> m_ways;
    double m_bend = 0, m_grams = 0, m_volume = 0;
    int m_rounds = 0;
    bool m_solved = false;
};

} // namespace tabcad
