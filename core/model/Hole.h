#pragma once

namespace tabcad {

// What a metric screw needs, in mm. Clearance holes: ISO 273. Counterbores: DIN 974-1 and -2 for the socket heads of ISO 4762.
// Countersinks of 90 degrees: the largest head of ISO 10642.
struct ScrewSize {
    double nominal;
    double close, normal, loose; // clearance holes
    double drill;                // before a thread is cut
    double bore, sunk;           // counterbore: diameter and depth
    double sink;                 // countersink: diameter
};
constexpr ScrewSize kScrews[] = {
    {3, 3.2, 3.4, 3.6, 2.5, 6.5, 3.4, 6.72},
    {4, 4.3, 4.5, 4.8, 3.3, 8, 4.4, 8.96},
    {5, 5.3, 5.5, 5.8, 4.2, 10, 5.4, 11.2},
    {6, 6.4, 6.6, 7, 5, 11, 6.4, 13.44},
    {8, 8.4, 9, 10, 6.8, 15, 8.6, 17.92},
    {10, 10.5, 11, 12, 8.5, 18, 10.6, 22.4},
    {12, 13, 13.5, 14.5, 10.2, 20, 12.6, 26.88},
};
inline const ScrewSize* screwSize(double nominal) {
    for (const auto& s : kScrews) if (s.nominal == nominal) return &s;
    return nullptr;
}

} // namespace tabcad
