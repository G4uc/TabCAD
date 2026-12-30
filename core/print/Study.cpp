#include "Study.h"
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <map>
#include <numeric>
#include <thread>

namespace tabcad {
// Typical values of printed samples from data sheets, not of the bare plastic
const std::vector<PrintMaterial>& printMaterials() {
    static const std::vector<PrintMaterial> all{{"pla", 2600, 35, 28, 1.24}, {"petg", 1800, 34, 24, 1.27}, {"abs", 2200, 33, 26, 1.05}, {"asa", 2450, 37, 29, 1.07}, {"pacf", 3860, 92, 47, 1.06}, {"tpu", 60, 27, 20, 1.22}};
    return all;
}
const std::vector<PrintInfill>& printInfills() {
    static const std::vector<PrintInfill> all{{"gyroid", 0.42, 1.10}, {"grid", 0.45, 1.30}, {"cubic", 0.38, 1.15}, {"honeycomb", 0.40, 1.10}, {"triangles", 0.38, 1.15}, {"lines", 0.32, 1.50}};
    return all;
}

namespace {
constexpr double kNu = 0.35;
constexpr int kBoxes = 9000;       // about so many boxes hold the part: finer ones hardly change the result
constexpr size_t kMostBoxes = 2'000'000; // with the empty ones around it
constexpr float kSteep = 0.7072f;  // what leans over by more than 45° needs a support
constexpr double kAir = 0.15;      // so much of a support is plastic
using M24 = std::array<float, 576>; // by columns

int cores() { return int(std::clamp(std::thread::hardware_concurrency(), 1u, 4u)); }

class Barrier { // the threads wait for each other many times in a millisecond: too often to sleep
public:
    explicit Barrier(int n) : m_n(n) {}
    void wait() {
        const int round = m_round.load(std::memory_order_acquire);
        if (m_in.fetch_add(1, std::memory_order_acq_rel) + 1 == m_n) { m_in.store(0, std::memory_order_relaxed); m_round.store(round + 1, std::memory_order_release); return; }
        for (int i = 0; m_round.load(std::memory_order_acquire) == round; ++i) if (i > 200) std::this_thread::yield();
    }
private:
    const int m_n;
    std::atomic<int> m_in{0}, m_round{0};
};

// Solves A x = b in place for small matrices; `n` columns on the right
void solveSmall(double* a, int size, double* b, int n) {
    for (int i = 0; i < size; ++i) {
        int best = i;
        for (int k = i + 1; k < size; ++k) if (std::abs(a[k * size + i]) > std::abs(a[best * size + i])) best = k;
        if (best != i) { for (int c = 0; c < size; ++c) std::swap(a[i * size + c], a[best * size + c]); for (int c = 0; c < n; ++c) std::swap(b[i * n + c], b[best * n + c]); }
        const double d = 1 / a[i * size + i];
        for (int k = 0; k < size; ++k) {
            if (k == i) continue;
            const double f = a[k * size + i] * d;
            if (f == 0) continue;
            for (int c = i; c < size; ++c) a[k * size + c] -= f * a[i * size + c];
            for (int c = 0; c < n; ++c) b[k * n + c] -= f * b[i * n + c];
        }
    }
    for (int i = 0; i < size; ++i) for (int c = 0; c < n; ++c) b[i * n + c] /= a[i * size + i];
}

// Corner i of a box: bit 0 = x, bit 1 = y, bit 2 = z
inline double sign(int i, int axis) { return i >> axis & 1 ? 1 : -1; }

struct Element { // for a stiffness of 1
    M24 k{};
    std::array<float, 48 * 24> strain{}; // six strains in each of the 8 corners
};
Element elementOf(const double h[3]) {
    double d[6][6] = {};
    const double f = 1 / ((1 + kNu) * (1 - 2 * kNu));
    for (int i = 0; i < 3; ++i) { for (int j = 0; j < 3; ++j) d[i][j] = f * (i == j ? 1 - kNu : kNu); d[i + 3][i + 3] = f * (1 - 2 * kNu) / 2; }
    // strains: xx yy zz xy yz zx
    const auto put = [](double (*b)[33], int col, const double g[3]) {
        b[0][col] = g[0]; b[1][col + 1] = g[1]; b[2][col + 2] = g[2];
        b[3][col] = g[1]; b[3][col + 1] = g[0]; b[4][col + 1] = g[2]; b[4][col + 2] = g[1]; b[5][col] = g[2]; b[5][col + 2] = g[0];
    };
    const auto fill = [&](const double at[3], double (*b)[33]) {
        std::memset(b, 0, sizeof(double) * 6 * 33);
        for (int i = 0; i < 8; ++i) {
            double g[3];
            for (int a = 0; a < 3; ++a) { g[a] = sign(i, a) * 2 / h[a] / 8; for (int o = 0; o < 3; ++o) if (o != a) g[a] *= 1 + sign(i, o) * at[o]; }
            put(b, i * 3, g);
        }
        for (int a = 0; a < 3; ++a) { double g[3] = {}; g[a] = -2 * at[a] * 2 / h[a]; put(b, 24 + a * 3, g); }
    };
    std::vector<double> k(33 * 33);
    const double w = h[0] * h[1] * h[2] / 8, q = 1 / std::sqrt(3.);
    double b[6][33];
    for (int p = 0; p < 8; ++p) {
        const double at[3] = {sign(p, 0) * q, sign(p, 1) * q, sign(p, 2) * q};
        fill(at, b);
        double db[6][33] = {};
        for (int i = 0; i < 6; ++i) for (int j = 0; j < 6; ++j) if (d[i][j] != 0) for (int c = 0; c < 33; ++c) db[i][c] += d[i][j] * b[j][c];
        for (int r = 0; r < 33; ++r) for (int i = 0; i < 6; ++i) if (b[i][r] != 0) for (int c = 0; c < 33; ++c) k[size_t(r * 33 + c)] += w * b[i][r] * db[i][c];
    }
    double inner[81], t[9 * 24];
    for (int r = 0; r < 9; ++r) { for (int c = 0; c < 9; ++c) inner[r * 9 + c] = k[size_t((24 + r) * 33 + 24 + c)]; for (int c = 0; c < 24; ++c) t[r * 24 + c] = -k[size_t((24 + r) * 33 + c)]; }
    solveSmall(inner, 9, t, 24);
    Element e;
    for (int r = 0; r < 24; ++r) for (int c = 0; c < 24; ++c) {
        double v = k[size_t(r * 33 + c)];
        for (int i = 0; i < 9; ++i) v += k[size_t(r * 33 + 24 + i)] * t[i * 24 + c];
        e.k[size_t(c * 24 + r)] = float(v);
    }
    for (int p = 0; p < 8; ++p) {
        const double at[3] = {sign(p, 0), sign(p, 1), sign(p, 2)};
        fill(at, b);
        for (int i = 0; i < 6; ++i) for (int c = 0; c < 24; ++c) {
            double v = b[i][c];
            for (int m = 0; m < 9; ++m) v += b[i][24 + m] * t[m * 24 + c];
            e.strain[size_t((p * 6 + i) * 24 + c)] = float(v);
        }
    }
    return e;
}

std::array<double, 9> turnFor(const double down[3]) { // the part turns so that `down` points to the plate, by the shortest way
    const double u[3] = {-down[0], -down[1], -down[2]};
    if (u[2] < -0.999999) return {1, 0, 0, 0, -1, 0, 0, 0, -1};
    const double vx = u[1], vy = -u[0], f = 1 / (1 + u[2]); // u x z
    return {1 - vy * vy * f, vx * vy * f, vy, vx * vy * f, 1 - vx * vx * f, -vx, -vy, vx, u[2]};
}
void turned(const std::array<double, 9>& t, const float p[3], float out[3]) {
    for (int r = 0; r < 3; ++r) out[r] = float(t[size_t(r * 3)] * p[0] + t[size_t(r * 3 + 1)] * p[1] + t[size_t(r * 3 + 2)] * p[2]);
}
} // namespace

struct PrintStudy::Grid {
    int n[3] = {1, 1, 1};       // boxes
    double h[3] = {1, 1, 1}, low[3] = {};
    std::vector<float> filled;  // 0..1, for every box
    std::vector<float> area;    // mm² of the surface in it
    std::vector<int> depth;     // how many boxes it is from the outside, from 1; 0 = empty
    Element element;
    // for the last setup
    std::vector<int> boxes;     // that take part, by layers of the longest axis
    std::vector<float> stiff;   // of these, 0..1
    std::vector<float> core;    // how much of each is infill
    std::vector<std::array<int, 8>> corners;
    std::vector<int> slab;      // where every layer begins in `boxes`
    std::vector<int> node;      // number of each corner of the grid, -1 = none
    std::vector<std::array<float, 3>> place, move; // of the numbered ones; `move` for 1 MPa of stiffness
    std::vector<std::array<float, 6>> strain;
    std::vector<float> coreAt;
    std::vector<char> held;
    std::string key, pushed; // of what was solved
    int box(int x, int y, int z) const { return (z * n[1] + y) * n[0] + x; }
    int corner(int x, int y, int z) const { return (z * (n[1] + 1) + y) * (n[0] + 1) + x; }
    bool in(int x, int y, int z) const { return x >= 0 && y >= 0 && z >= 0 && x < n[0] && y < n[1] && z < n[2]; }
    void cellAt(const double p[3], int c[3]) const { for (int k = 0; k < 3; ++k) c[k] = std::clamp(int(std::floor((p[k] - low[k]) / h[k])), 0, n[k] - 1); }
};

namespace {
// The heights where a vertical line enters and leaves the triangles, for a raster of lines
template <class Hit> void raster(const std::vector<std::array<float, 3>>& p, double x0, double y0, double dx, double dy, int nx, int ny, Hit hit) {
    for (size_t t = 0; t + 2 < p.size(); t += 3) {
        const auto &a = p[t], &b = p[t + 1], &c = p[t + 2];
        const double ax = (a[0] - x0) / dx, ay = (a[1] - y0) / dy, bx = (b[0] - x0) / dx, by = (b[1] - y0) / dy, cx = (c[0] - x0) / dx, cy = (c[1] - y0) / dy;
        const double det = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay);
        if (det == 0) continue;
        const int fromY = std::max(0, int(std::ceil(std::min({ay, by, cy})))), toY = std::min(ny - 1, int(std::floor(std::max({ay, by, cy}))));
        const int fromX = std::max(0, int(std::ceil(std::min({ax, bx, cx})))), toX = std::min(nx - 1, int(std::floor(std::max({ax, bx, cx}))));
        const double g = det > 0 ? 1 : -1;
        // a line exactly on a side belongs to one of the two triangles
        const auto edge = [g](double px, double py, double qx, double qy, double x, double y) {
            if (g < 0) { std::swap(px, qx); std::swap(py, qy); }
            const bool order = px < qx || (px == qx && py < qy);
            const double v = order ? (qx - px) * (y - py) - (qy - py) * (x - px) : -((px - qx) * (y - qy) - (py - qy) * (x - qx));
            return v > 0 || (v == 0 && ((qy - py) < 0 || ((qy - py) == 0 && (qx - px) > 0)));
        };
        for (int y = fromY; y <= toY; ++y) for (int x = fromX; x <= toX; ++x) {
            if (!edge(ax, ay, bx, by, x, y) || !edge(bx, by, cx, cy, x, y) || !edge(cx, cy, ax, ay, x, y)) continue;
            const double u = ((x - ax) * (cy - ay) - (cx - ax) * (y - ay)) / det, v = ((bx - ax) * (y - ay) - (x - ax) * (by - ay)) / det;
            hit(x, y, float(a[2] + u * (b[2] - a[2]) + v * (c[2] - a[2])), det > 0, t); // det > 0: the outside is above
        }
    }
}
template <class F> void spots(const TriVertex* t, double size, F f) { // points of a triangle that are no farther apart than this, with their share of the area
    double e[2][3], c[3], longest = 0;
    for (int k = 0; k < 3; ++k) { e[0][k] = double(t[1].p[k]) - t[0].p[k]; e[1][k] = double(t[2].p[k]) - t[0].p[k]; }
    c[0] = e[0][1] * e[1][2] - e[0][2] * e[1][1]; c[1] = e[0][2] * e[1][0] - e[0][0] * e[1][2]; c[2] = e[0][0] * e[1][1] - e[0][1] * e[1][0];
    const double area = std::sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2]) / 2;
    if (!(area > 0)) return;
    for (const auto& s : e) longest = std::max(longest, s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
    double third = 0;
    for (int k = 0; k < 3; ++k) third += (e[0][k] - e[1][k]) * (e[0][k] - e[1][k]);
    const int n = std::clamp(int(std::ceil(std::sqrt(std::max(longest, third)) / size)), 1, 400);
    const double normal[3] = {c[0] / area / 2, c[1] / area / 2, c[2] / area / 2}, share = area / n / n;
    for (int i = 0; i < n; ++i) for (int j = 0; j < 2 * (n - i) - 1; ++j) {
        const double u = (i + (j % 2 ? 2. : 1.) / 3) / n, v = (j / 2 + (j % 2 ? 2. : 1.) / 3) / n;
        const double p[3] = {t[0].p[0] + u * e[0][0] + v * e[1][0], t[0].p[1] + u * e[0][1] + v * e[1][1], t[0].p[2] + u * e[0][2] + v * e[1][2]};
        f(p, normal, share);
    }
}
} // namespace

PrintStudy::PrintStudy(std::shared_ptr<const Mesh> mesh) : m_mesh(std::move(mesh)) {
    if (!m_mesh || m_mesh->triangles.empty()) return;
    double area = 0;
    const auto weigh = [&] { const auto& t = m_mesh->triangles; m_volume = area = 0; for (size_t i = 0; i + 2 < t.size(); i += 3) {
        const float *a = t[i].p, *b = t[i + 1].p, *c = t[i + 2].p;
        const double x = double(b[1] - a[1]) * (c[2] - a[2]) - double(b[2] - a[2]) * (c[1] - a[1]), y = double(b[2] - a[2]) * (c[0] - a[0]) - double(b[0] - a[0]) * (c[2] - a[2]), z = double(b[0] - a[0]) * (c[1] - a[1]) - double(b[1] - a[1]) * (c[0] - a[0]);
        area += std::sqrt(x * x + y * y + z * z) / 2;
        m_volume += (x * (a[0] - m_mesh->min[0]) + y * (a[1] - m_mesh->min[1]) + z * (a[2] - m_mesh->min[2])) / 6;
    } };
    weigh();
    if (m_volume < 0) { // some files have the outside inside
        auto other = std::make_shared<Mesh>(*m_mesh);
        for (size_t i = 0; i + 2 < other->triangles.size(); i += 3) std::swap(other->triangles[i + 1], other->triangles[i + 2]);
        for (auto& v : other->triangles) for (float& x : v.n) x = -x;
        m_mesh = std::move(other);
        weigh();
    }
    const auto& t = m_mesh->triangles;
    auto g = std::make_unique<Grid>();
    const double around = std::max({double(m_mesh->max[0]) - m_mesh->min[0], double(m_mesh->max[1]) - m_mesh->min[1], double(m_mesh->max[2]) - m_mesh->min[2], 1e-3});
    if (!(m_volume > area * around * 1e-7)) { // only a sheet: it can be laid down and looked at
        m_volume = 0;
        for (int k = 0; k < 3; ++k) { g->low[k] = m_mesh->min[k]; g->h[k] = around; }
        m_grid = std::move(g);
        findWays();
        return;
    }
    double h = std::cbrt(m_volume / kBoxes);
    // many boxes of a thin part are cut by its surface and count, too
    h = std::max(h, std::cbrt(m_volume / kBoxes) * std::min(1.6, 1 + 0.12 * area * h / m_volume));
    size_t all = 0;
    for (;; h *= 1.1) { // little material in a wide space would need far too many boxes, most of them empty
        for (int k = 0; k < 3; ++k) {
            const double size = std::max(double(m_mesh->max[k]) - m_mesh->min[k], 1e-3);
            g->n[k] = std::clamp(int(std::lround(size / h)), 1, 400);
            g->h[k] = size / g->n[k];
            g->low[k] = m_mesh->min[k];
        }
        all = size_t(g->n[0]) * size_t(g->n[1]) * size_t(g->n[2]);
        if (all <= kMostBoxes) break;
    }
    g->filled.assign(all, 0);
    g->area.assign(all, 0);
    // 3 x 3 lines through every column of boxes
    constexpr int kLines = 3;
    const int nx = g->n[0] * kLines, ny = g->n[1] * kLines;
    std::vector<std::vector<std::pair<float, bool>>> hits(size_t(nx) * size_t(ny));
    std::vector<std::array<float, 3>> p(t.size());
    for (size_t i = 0; i < t.size(); ++i) p[i] = {t[i].p[0], t[i].p[1], t[i].p[2]};
    const double dx = g->h[0] / kLines, dy = g->h[1] / kLines;
    raster(p, g->low[0] + dx * 0.5003, g->low[1] + dy * 0.4996, dx, dy, nx, ny, [&](int x, int y, float z, bool up, size_t) { hits[size_t(y) * size_t(nx) + size_t(x)].emplace_back(z, up); });
    for (int y = 0; y < ny; ++y) for (int x = 0; x < nx; ++x) {
        auto& row = hits[size_t(y) * size_t(nx) + size_t(x)];
        std::sort(row.begin(), row.end());
        int inside = 0;
        for (size_t i = 0; i + 1 < row.size(); ++i) {
            inside += row[i].second ? -1 : 1;
            if (inside <= 0) continue;
            const double from = (row[i].first - g->low[2]) / g->h[2], to = (row[i + 1].first - g->low[2]) / g->h[2];
            for (int z = std::max(0, int(from)); z < g->n[2] && z < to; ++z)
                g->filled[size_t(g->box(x / kLines, y / kLines, z))] += float(std::max(0., std::min(to, z + 1.) - std::max(from, double(z)))) / (kLines * kLines);
        }
    }
    const double fine = std::min({g->h[0], g->h[1], g->h[2]});
    for (size_t i = 0; i + 2 < t.size(); i += 3) spots(&t[i], fine, [&](const double* q, const double* n, double share) {
        const double in[3] = {q[0] - n[0] * 0.1 * g->h[0], q[1] - n[1] * 0.1 * g->h[1], q[2] - n[2] * 0.1 * g->h[2]};
        int c[3];
        g->cellAt(in, c);
        g->area[size_t(g->box(c[0], c[1], c[2]))] += float(share);
    });
    for (auto& f : g->filled) f = f < 0.06f ? 0 : std::min(f, 1.f);
    // how deep every box is
    g->depth.assign(all, 0);
    std::vector<std::array<int, 3>> now, next;
    static const int kSides[6][3] = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    for (int z = 0; z < g->n[2]; ++z) for (int y = 0; y < g->n[1]; ++y) for (int x = 0; x < g->n[0]; ++x) {
        const int b = g->box(x, y, z);
        if (g->filled[size_t(b)] <= 0) continue;
        bool outer = g->area[size_t(b)] > 0;
        for (const auto& s : kSides) outer |= !g->in(x + s[0], y + s[1], z + s[2]) || g->filled[size_t(g->box(x + s[0], y + s[1], z + s[2]))] <= 0;
        if (outer) { g->depth[size_t(b)] = 1; now.push_back({x, y, z}); }
    }
    for (int d = 2; !now.empty(); ++d, now.swap(next)) {
        next.clear();
        for (const auto& c : now) for (const auto& s : kSides) {
            const int x = c[0] + s[0], y = c[1] + s[1], z = c[2] + s[2];
            if (!g->in(x, y, z)) continue;
            const auto b = size_t(g->box(x, y, z));
            if (g->filled[b] > 0 && g->depth[b] == 0) { g->depth[b] = d; next.push_back({x, y, z}); }
        }
    }
    g->element = elementOf(g->h);
    m_grid = std::move(g);
    findWays();
}
PrintStudy::~PrintStudy() = default;
double PrintStudy::grams() const { return m_grams * printMaterials()[size_t(m_setup.material)].weight; }
int PrintStudy::boxes() const { return m_grid ? int(m_grid->boxes.size()) : 0; }
double PrintStudy::supportGrams(const PrintWay& w) const { return w.support * kAir * printMaterials()[size_t(m_setup.material)].weight; }

std::string PrintStudy::solve(const PrintSetup& setup) {
    if (!m_grid || !(m_volume > 0)) return "This part cannot be simulated.";
    Grid& g = *m_grid;
    m_setup = setup;
    const auto& infill = printInfills()[size_t(setup.infill)];
    std::string key;
    for (const auto f : setup.fixed) key += " f" + std::to_string(f);
    for (const auto f : setup.loaded) key += " l" + std::to_string(f);
    const double length = std::sqrt(setup.way[0] * setup.way[0] + setup.way[1] * setup.way[1] + setup.way[2] * setup.way[2]);
    if (!(length > 0) || !(setup.force > 0)) return "Enter a force above zero.";
    for (const double w : setup.way) key += ' ' + std::to_string(w / length);
    const bool pushed = key == g.pushed; // the same faces and the same direction as the last time
    g.pushed = key;
    key += ' ' + std::to_string(setup.walls) + ' ' + std::to_string(setup.line) + ' ' + infill.key + ' ' + std::to_string(setup.density);
    if (m_solved && key == g.key) { judge(); return {}; } // only the material, the layers or the size of the force
    m_solved = false;

    const size_t all = g.filled.size();
    std::vector<float> stiff(all), core(all);
    const double shell = setup.walls * setup.line, rho = std::clamp(setup.density, 0.01, 1.), thin = rho * (infill.share + (1 - infill.share) * rho * rho);
    const double boxVolume = g.h[0] * g.h[1] * g.h[2], size = std::cbrt(boxVolume);
    double solid = 0, inside = 0;
    for (size_t i = 0; i < all; ++i) {
        const double f = g.filled[i];
        if (f <= 0) continue;
        double wall = g.depth[i] == 1 ? std::max(g.area[i] * shell / boxVolume, shell / size - 0.5) : shell / size - (g.depth[i] - 1);
        wall = std::clamp(wall, 0., f);
        stiff[i] = float(wall + (f - wall) * thin);
        core[i] = float((f - wall) / f);
        solid += wall * boxVolume;
        inside += (f - wall) * boxVolume;
    }
    m_grams = (solid + inside * rho) / 1000; // for 1 g/cm³

    // Which boxes hold together with a fixed face
    const auto& t = m_mesh->triangles;
    // The box under a point of the surface; its own may be too empty to count
    const auto under = [&](const double* p, const double* n, int c[3]) {
        for (const double deep : {0.1, 0.6, 1.1}) {
            const double q[3] = {p[0] - n[0] * deep * g.h[0], p[1] - n[1] * deep * g.h[1], p[2] - n[2] * deep * g.h[2]};
            g.cellAt(q, c);
            if (stiff[size_t(g.box(c[0], c[1], c[2]))] > 0) return true;
        }
        return false;
    };
    const double fine = std::min({g.h[0], g.h[1], g.h[2]}) * 0.7;
    const size_t cornerCount = size_t(g.n[0] + 1) * size_t(g.n[1] + 1) * size_t(g.n[2] + 1);
    std::vector<char> held(cornerCount, 0), reached(all, 0);
    std::vector<int> queue;
    const auto weights = [&](const double* p, const int c[3], double w[8]) {
        double at[3];
        for (int k = 0; k < 3; ++k) at[k] = std::clamp((p[k] - g.low[k]) / g.h[k] - c[k], 0., 1.);
        for (int i = 0; i < 8; ++i) { w[i] = 1; for (int k = 0; k < 3; ++k) w[i] *= i >> k & 1 ? at[k] : 1 - at[k]; }
    };
    for (const size_t i : facesOf(setup.fixed, false)) spots(&t[i], fine, [&](const double* p, const double* n, double) {
        int c[3];
        if (!under(p, n, c)) return;
        double w[8];
        weights(p, c, w);
        for (int k = 0; k < 8; ++k) if (w[k] > 0.12) held[size_t(g.corner(c[0] + (k & 1), c[1] + (k >> 1 & 1), c[2] + (k >> 2)))] = 1;
        const int b = g.box(c[0], c[1], c[2]);
        if (!reached[size_t(b)]) { reached[size_t(b)] = 1; queue.push_back(b); }
    });
    if (queue.empty()) return "Choose a face that is held.";
    static const int kSides[6][3] = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    for (size_t i = 0; i < queue.size(); ++i) {
        const int b = queue[i], x = b % g.n[0], y = b / g.n[0] % g.n[1], z = b / g.n[0] / g.n[1];
        for (const auto& s : kSides) {
            if (!g.in(x + s[0], y + s[1], z + s[2])) continue;
            const int o = g.box(x + s[0], y + s[1], z + s[2]);
            if (stiff[size_t(o)] > 0 && !reached[size_t(o)]) { reached[size_t(o)] = 1; queue.push_back(o); }
        }
    }
    // Layers of the longest axis: two that are not beside each other share no corner, so several threads can work on them
    const int along = g.n[0] >= g.n[1] && g.n[0] >= g.n[2] ? 0 : g.n[1] >= g.n[2] ? 1 : 2;
    const auto level = [&](int b) { return along == 0 ? b % g.n[0] : along == 1 ? b / g.n[0] % g.n[1] : b / g.n[0] / g.n[1]; };
    std::sort(queue.begin(), queue.end(), [&](int a, int b) { const int l = level(a), m = level(b); return l != m ? l < m : a < b; });
    g.boxes = queue;
    g.slab.assign(1, 0);
    for (size_t i = 1; i < queue.size(); ++i) if (level(queue[i]) != level(queue[i - 1])) g.slab.push_back(int(i));
    g.slab.push_back(int(queue.size()));
    const std::vector<int> oldNode = std::move(g.node);
    const auto oldMove = std::move(g.move);
    g.node.assign(cornerCount, -1);
    g.place.clear();
    g.held.clear();
    g.corners.resize(queue.size());
    g.stiff.resize(queue.size());
    g.core.resize(queue.size());
    for (size_t i = 0; i < queue.size(); ++i) {
        const int b = queue[i], x = b % g.n[0], y = b / g.n[0] % g.n[1], z = b / g.n[0] / g.n[1];
        g.stiff[i] = std::max(stiff[size_t(b)], 1e-3f);
        g.core[i] = core[size_t(b)];
        for (int k = 0; k < 8; ++k) {
            const int cx = x + (k & 1), cy = y + (k >> 1 & 1), cz = z + (k >> 2), c = g.corner(cx, cy, cz);
            if (g.node[size_t(c)] < 0) {
                g.node[size_t(c)] = int(g.place.size());
                g.place.push_back({float(g.low[0] + cx * g.h[0]), float(g.low[1] + cy * g.h[1]), float(g.low[2] + cz * g.h[2])});
                g.held.push_back(held[size_t(c)]);
            }
            g.corners[i][size_t(k)] = g.node[size_t(c)];
        }
    }
    const size_t n = g.place.size() * 3;
    std::vector<double> force(n, 0);
    double sum = 0;
    for (const size_t i : facesOf(setup.loaded, true)) spots(&t[i], fine, [&](const double* p, const double* nn, double share) {
        int c[3];
        if (!under(p, nn, c) || !reached[size_t(g.box(c[0], c[1], c[2]))]) return;
        double w[8];
        weights(p, c, w);
        sum += share;
        for (int k = 0; k < 8; ++k) {
            const int at = g.node[size_t(g.corner(c[0] + (k & 1), c[1] + (k >> 1 & 1), c[2] + (k >> 2)))];
            for (int a = 0; a < 3; ++a) force[size_t(at * 3 + a)] += share * w[k] * setup.way[a] / length;
        }
    });
    if (!(sum > 0)) return "The force does not reach the held faces.";
    double norm = 0;
    for (size_t i = 0; i < n; ++i) { force[i] = g.held[i / 3] ? 0. : force[i] / sum; norm += force[i] * force[i]; }
    if (!(norm > 0)) return "The force pushes only on what is held.";

    // ---- a coarse picture of the part: blocks of corners that move and turn as one. It takes the slow, wide movements out of the solver.
    double block = 5;
    std::vector<int> blockOf(g.place.size());
    std::vector<std::array<double, 4>> middle;
    for (;; block *= 1.3) {
        std::map<std::array<int, 3>, int> known;
        middle.clear();
        for (size_t i = 0; i < g.place.size(); ++i) {
            std::array<int, 3> c;
            for (size_t k = 0; k < 3; ++k) c[k] = int((g.place[i][k] - g.low[k]) / g.h[k] / block + 1e-4);
            const auto [at, fresh] = known.try_emplace(c, int(middle.size()));
            if (fresh) middle.push_back({});
            blockOf[i] = at->second;
            auto& m = middle[size_t(at->second)];
            for (size_t k = 0; k < 3; ++k) m[k] += g.place[i][k];
            m[3] += 1;
        }
        if (middle.size() <= 110) break;
    }
    for (auto& m : middle) for (size_t k = 0; k < 3; ++k) m[k] /= m[3];
    const double unit = 1 / (size * block);
    const auto modes = [&](int i, double m[3][6]) { // how corner i follows the six movements of its block
        std::memset(m, 0, sizeof(double) * 18);
        if (g.held[size_t(i)]) return;
        const auto& c = middle[size_t(blockOf[size_t(i)])];
        const double x = (g.place[size_t(i)][0] - c[0]) * unit, y = (g.place[size_t(i)][1] - c[1]) * unit, z = (g.place[size_t(i)][2] - c[2]) * unit;
        for (int k = 0; k < 3; ++k) m[k][k] = 1;
        m[1][3] = -z; m[2][3] = y; m[0][4] = z; m[2][4] = -x; m[0][5] = -y; m[1][5] = x;
    };
    const int wide = int(middle.size()) * 6;
    std::vector<double> coarse(size_t(wide) * size_t(wide), 0);
    const auto& ke = g.element.k;
    for (size_t e = 0; e < g.boxes.size(); ++e) {
        const auto& c = g.corners[e];
        bool whole = true;
        for (size_t k = 0; k < 8; ++k) whole &= blockOf[size_t(c[k])] == blockOf[size_t(c[0])] && !g.held[size_t(c[k])];
        if (whole) continue; // a box that only moves as one has no forces in it
        double m[8][3][6], km[24][6];
        for (size_t k = 0; k < 8; ++k) modes(c[k], m[k]);
        for (size_t b = 0; b < 8; ++b) {
            std::memset(km, 0, sizeof km);
            for (size_t a = 0; a < 3; ++a) for (int q = 0; q < 6; ++q) if (m[b][a][q] != 0) for (size_t r = 0; r < 24; ++r) km[r][q] += ke[(b * 3 + a) * 24 + r] * m[b][a][q];
            const int to = blockOf[size_t(c[b])] * 6;
            for (size_t a = 0; a < 8; ++a) {
                const int from = blockOf[size_t(c[a])] * 6;
                for (int p = 0; p < 6; ++p) for (int q = 0; q < 6; ++q) {
                    double v = 0;
                    for (size_t r = 0; r < 3; ++r) v += m[a][r][p] * km[a * 3 + r][q];
                    coarse[size_t(from + p) * size_t(wide) + size_t(to + q)] += v * g.stiff[e];
                }
            }
        }
    }
    { // Cholesky; a movement that a block does not have is left out
        for (int j = 0; j < wide; ++j) {
            double* row = &coarse[size_t(j) * size_t(wide)];
            const double before = row[j];
            for (int k = 0; k < j; ++k) row[j] -= row[k] * row[k];
            const bool gone = !(row[j] > before * 1e-7) || !(before > 0);
            const double d = gone ? 0 : std::sqrt(row[j]);
            row[j] = d;
            for (int i = j + 1; i < wide; ++i) {
                double* r = &coarse[size_t(i) * size_t(wide)];
                if (gone) { r[j] = 0; continue; }
                double v = r[j];
                for (int k = 0; k < j; ++k) v -= r[k] * row[k];
                r[j] = v / d;
            }
        }
    }
    std::vector<double> diagonal(n, 0);
    for (size_t e = 0; e < g.boxes.size(); ++e) for (size_t k = 0; k < 24; ++k) diagonal[size_t(g.corners[e][k / 3]) * 3 + k % 3] += ke[k * 25] * g.stiff[e];
    for (size_t i = 0; i < n; ++i) diagonal[i] = g.held[i / 3] ? 0 : 1 / diagonal[i];

    // ---- conjugate gradients, on several cores
    std::vector<double> x(n, 0), r(force), z(n), d(n), kd(n);
    if (pushed && oldNode.size() == g.node.size() && !oldMove.empty()) // the last result is close, when only the infill changed
        for (size_t c = 0; c < oldNode.size(); ++c) if (oldNode[c] >= 0 && g.node[c] >= 0 && !g.held[size_t(g.node[c])]) for (size_t k = 0; k < 3; ++k) x[size_t(g.node[c]) * 3 + k] = oldMove[size_t(oldNode[c])][k];
    const int slabs = int(g.slab.size()) - 1, threads = std::max(1, std::min(cores(), slabs / 2));
    Barrier barrier(threads);
    std::vector<double> parts(size_t(threads) * 16, 0); // each thread adds in a cache line of its own
    std::vector<double> small(static_cast<size_t>(wide), 0);
    std::atomic<int> turnAt{0};
    double rz = 0, alpha = 0, beta = 0, energy = 0;
    bool done = false;
    int rounds = 0;
    const auto total = [&] { double s = 0; for (int i = 0; i < threads; ++i) s += parts[size_t(i) * 16]; return s; };
    const auto times = [&](int me, const std::vector<double>& u, std::vector<double>& out) { // out = K u
        const size_t from = n * size_t(me) / size_t(threads), to = n * size_t(me + 1) / size_t(threads);
        std::fill(out.begin() + long(from), out.begin() + long(to), 0.);
        for (int odd = 0; odd < 2; ++odd) {
            if (me == 0) turnAt.store(odd);
            barrier.wait();
            for (int s = turnAt.fetch_add(2); s < slabs; s = turnAt.fetch_add(2)) for (int e = g.slab[size_t(s)]; e < g.slab[size_t(s + 1)]; ++e) {
                const auto& c = g.corners[size_t(e)];
                float in[24], f[24] = {};
                // How far each corner moves against the first one: that is little, so that short numbers are exact enough
                const double* first = &u[size_t(c[0]) * 3];
                for (size_t k = 0; k < 8; ++k) for (size_t a = 0; a < 3; ++a) in[k * 3 + a] = float(u[size_t(c[k]) * 3 + a] - first[a]);
                for (size_t b = 0; b < 24; ++b) { const float v = in[b]; const float* col = &ke[b * 24]; for (size_t i = 0; i < 24; ++i) f[i] += col[i] * v; }
                const float w = g.stiff[size_t(e)];
                for (size_t k = 0; k < 8; ++k) for (size_t a = 0; a < 3; ++a) out[size_t(c[k]) * 3 + a] += double(w * f[k * 3 + a]);
            }
            barrier.wait();
        }
        for (size_t i = from; i < to; ++i) if (g.held[i / 3]) out[i] = 0;
    };
    const auto smooth = [&](int me) { // z = what the coarse picture and the diagonal make of r
        const size_t from = n * size_t(me) / size_t(threads), to = n * size_t(me + 1) / size_t(threads);
        for (size_t i = from; i < to; ++i) z[i] = r[i] * diagonal[i];
        if (me == 0) { // little work, so that one thread does it
            std::fill(small.begin(), small.end(), 0.);
            double m[3][6];
            for (size_t i = 0; i < g.place.size(); ++i) { modes(int(i), m); double* s = &small[size_t(blockOf[i]) * 6]; for (size_t a = 0; a < 3; ++a) for (int q = 0; q < 6; ++q) s[q] += m[a][q] * r[i * 3 + a]; }
            for (int i = 0; i < wide; ++i) { const double* row = &coarse[size_t(i) * size_t(wide)]; double v = small[size_t(i)]; for (int k = 0; k < i; ++k) v -= row[k] * small[size_t(k)]; small[size_t(i)] = row[i] > 0 ? v / row[i] : 0; }
            for (int i = wide - 1; i >= 0; --i) { const double* row = &coarse[size_t(i) * size_t(wide)]; const double v = small[size_t(i)] = row[i] > 0 ? small[size_t(i)] / row[i] : 0; for (int k = 0; k < i; ++k) small[size_t(k)] -= row[k] * v; }
        }
        barrier.wait();
        for (size_t i = (from + 2) / 3; i < (to + 2) / 3 && i < g.place.size(); ++i) { double m[3][6]; modes(int(i), m); const double* s = &small[size_t(blockOf[i]) * 6]; for (size_t a = 0; a < 3; ++a) { double v = 0; for (int q = 0; q < 6; ++q) v += m[a][q] * s[q]; z[i * 3 + a] += v; } }
        barrier.wait();
        double s = 0;
        for (size_t i = from; i < to; ++i) s += r[i] * z[i];
        parts[size_t(me) * 16] = s;
        barrier.wait();
    };
    const auto work = [&](int me) {
        const size_t from = n * size_t(me) / size_t(threads), to = n * size_t(me + 1) / size_t(threads);
        times(me, x, kd);
        for (size_t i = from; i < to; ++i) r[i] = force[i] - kd[i];
        barrier.wait();
        smooth(me);
        if (me == 0) rz = total();
        barrier.wait();
        for (size_t i = from; i < to; ++i) d[i] = z[i];
        barrier.wait();
        for (int round = 0; round < 1500; ++round) {
            times(me, d, kd);
            double s = 0;
            for (size_t i = from; i < to; ++i) s += d[i] * kd[i];
            parts[size_t(me) * 16] = s;
            barrier.wait();
            if (me == 0) { const double dk = total(); alpha = dk > 0 ? rz / dk : 0; rounds = round + 1; }
            barrier.wait();
            const double a = alpha;
            s = 0;
            for (size_t i = from; i < to; ++i) { x[i] += a * d[i]; r[i] -= a * kd[i]; s += force[i] * x[i]; }
            parts[size_t(me) * 16] = s;
            barrier.wait();
            if (me == 0) energy = total();
            barrier.wait();
            smooth(me);
            // Compared with the work of the force: what is left over may be small and still bend a thin part
            if (me == 0) { const double next = total(); done = alpha == 0 || !(next > std::abs(energy) * 1e-7); beta = rz > 0 ? next / rz : 0; rz = next; }
            barrier.wait();
            if (done) return;
            const double b = beta;
            for (size_t i = from; i < to; ++i) d[i] = z[i] + b * d[i];
            barrier.wait();
        }
    };
    std::vector<std::thread> crew;
    for (int i = 1; i < threads; ++i) crew.emplace_back(work, i);
    work(0);
    for (auto& c : crew) c.join();
    m_rounds = rounds;
    for (const double v : x) if (!std::isfinite(v)) return "This part cannot be simulated.";

    g.move.resize(g.place.size());
    for (size_t i = 0; i < g.place.size(); ++i) g.move[i] = {float(x[i * 3]), float(x[i * 3 + 1]), float(x[i * 3 + 2])};
    // strains in the corners: the mean of the boxes around them
    g.strain.assign(g.place.size(), {});
    g.coreAt.assign(g.place.size(), 0);
    std::vector<float> weight(g.place.size(), 0);
    for (size_t e = 0; e < g.boxes.size(); ++e) {
        const float w = g.filled[size_t(g.boxes[e])];
        float in[24];
        for (size_t k = 0; k < 8; ++k) for (size_t a = 0; a < 3; ++a) in[k * 3 + a] = float(x[size_t(g.corners[e][k]) * 3 + a] - x[size_t(g.corners[e][0]) * 3 + a]);
        for (size_t k = 0; k < 8; ++k) {
            const auto to = size_t(g.corners[e][k]);
            for (size_t s = 0; s < 6; ++s) { const float* row = &g.element.strain[(k * 6 + s) * 24]; float v = 0; for (size_t c = 0; c < 24; ++c) v += row[c] * in[c]; g.strain[to][s] += w * v; }
            g.coreAt[to] += w * g.core[e];
            weight[to] += w;
        }
    }
    for (size_t i = 0; i < g.place.size(); ++i) { for (auto& s : g.strain[i]) s /= weight[i]; g.coreAt[i] /= weight[i]; }
    g.key = key;
    m_solved = true;
    judge();
    return {};
}

std::vector<size_t> PrintStudy::facesOf(const std::vector<std::uint32_t>& faces, bool top) const {
    const auto& t = m_mesh->triangles;
    std::vector<size_t> found;
    if (!faces.empty()) {
        for (size_t i = 0; i + 2 < t.size(); i += 3) if (std::find(faces.begin(), faces.end(), t[i].id) != faces.end()) found.push_back(i);
        return found;
    }
    // without a choice: what lies lowest or highest
    const double step = m_grid ? m_grid->h[2] : 1;
    const float level = top ? m_mesh->max[2] : m_mesh->min[2], near = float(std::max(step * 0.05, 1e-3));
    for (size_t i = 0; i + 2 < t.size(); i += 3) if (std::abs(t[i].p[2] - level) < near && std::abs(t[i + 1].p[2] - level) < near && std::abs(t[i + 2].p[2] - level) < near) found.push_back(i);
    if (found.empty()) for (size_t i = 0; i + 2 < t.size(); i += 3) if (std::abs((t[i].p[2] + t[i + 1].p[2] + t[i + 2].p[2]) / 3 - level) < step) found.push_back(i);
    return found;
}

namespace {
struct Stress { double xx, yy, zz, xy, yz, zx; };
Stress stressOf(const std::array<float, 6>& e) { // for a stiffness of 1
    const double f = 1 / ((1 + kNu) * (1 - 2 * kNu)), g = f * (1 - 2 * kNu) / 2, s = f * kNu * (double(e[0]) + e[1] + e[2]), k = f * (1 - 2 * kNu);
    return {s + k * e[0], s + k * e[1], s + k * e[2], g * e[3], g * e[4], g * e[5]};
}
double mises(const Stress& s) { return std::sqrt(std::max(0., ((s.xx - s.yy) * (s.xx - s.yy) + (s.yy - s.zz) * (s.yy - s.zz) + (s.zz - s.xx) * (s.zz - s.xx)) / 2 + 3 * (s.xy * s.xy + s.yz * s.yz + s.zx * s.zx))); }
} // namespace

std::vector<float> PrintStudy::load(const PrintWay& way) const {
    const Grid& g = *m_grid;
    const auto& m = printMaterials()[size_t(m_setup.material)];
    const double fine = std::clamp(1 - 0.9 * (m_setup.layer * 0.42 / m_setup.line - 0.2), 0.7, 1.2); // layers that are thin for their nozzle hold on to each other better
    const double inLayer = m.along * (1 + (fine - 1) * 0.3), between = m.across * fine, slide = between * 0.6, peak = printInfills()[size_t(m_setup.infill)].peak - 1;
    const double u[3] = {way.turn[6], way.turn[7], way.turn[8]};
    std::vector<float> out(g.strain.size());
    for (size_t i = 0; i < out.size(); ++i) {
        const Stress s = stressOf(g.strain[i]);
        const double t[3] = {s.xx * u[0] + s.xy * u[1] + s.zx * u[2], s.xy * u[0] + s.yy * u[1] + s.yz * u[2], s.zx * u[0] + s.yz * u[1] + s.zz * u[2]};
        const double pull = t[0] * u[0] + t[1] * u[1] + t[2] * u[2], shear = std::sqrt(std::max(0., t[0] * t[0] + t[1] * t[1] + t[2] * t[2] - pull * pull));
        const double apart = std::hypot(std::max(pull, 0.) / between, shear / slide);
        out[i] = float(std::max(mises(s) / inLayer, apart) * (1 + peak * g.coreAt[i]) * m_setup.force);
    }
    return out;
}
double PrintStudy::stressAt(const double p[3]) const {
    int c[3];
    m_grid->cellAt(p, c);
    double v = 0, sum = 0;
    for (int i = 0; i < 8; ++i) {
        const int at = m_grid->node[size_t(m_grid->corner(c[0] + (i & 1), c[1] + (i >> 1 & 1), c[2] + (i >> 2)))];
        if (at < 0) continue;
        double w = 1;
        for (int k = 0; k < 3; ++k) { const double f = std::clamp((p[k] - m_grid->low[k]) / m_grid->h[k] - c[k], 0., 1.); w *= i >> k & 1 ? f : 1 - f; }
        v += w * mises(stressOf(m_grid->strain[size_t(at)]));
        sum += w;
    }
    return sum > 0 ? v / sum * m_setup.force : 0;
}

double PrintStudy::bendScale() const { return std::max({m_mesh->max[0] - m_mesh->min[0], m_mesh->max[1] - m_mesh->min[1], m_mesh->max[2] - m_mesh->min[2]}) * 0.02; }

void PrintStudy::judge() {
    const auto& m = printMaterials()[size_t(m_setup.material)];
    double most = 0, least = 1e300;
    for (const auto& u : m_grid->move) most = std::max(most, double(u[0]) * u[0] + double(u[1]) * u[1] + double(u[2]) * u[2]);
    m_bend = std::sqrt(most) * m_setup.force / m.stiff;
    double best = 0, supports = m_volume / 1000 * 0.4;
    for (auto& w : m_ways) {
        auto all = load(w);
        const size_t skip = std::min(all.size() - 1, 2 + all.size() / 1000); // a single corner of the grid says little
        std::nth_element(all.begin(), all.begin() + long(skip), all.end(), std::greater<float>());
        w.holds = all[skip] > 0 ? m_setup.force / double(all[skip]) : 0;
        best = std::max(best, w.holds);
        least = std::min(least, w.support);
    }
    for (auto& w : m_ways) {
        const double foot = std::min(1., std::sqrt(w.contact) / std::max(w.high, 1e-6) * 1.5);
        w.score = 0.55 * (best > 0 ? w.holds / best : 0) + 0.33 * std::exp(-(w.support - least) / std::max(supports, 1e-6)) + 0.12 * foot;
    }
    std::stable_sort(m_ways.begin(), m_ways.end(), [](const PrintWay& a, const PrintWay& b) { return a.score > b.score; });
}

double PrintStudy::shiftOf(const PrintWay& way, double shift[3]) const {
    float low[3] = {1e30f, 1e30f, 1e30f}, high[3] = {-1e30f, -1e30f, -1e30f}, q[3];
    for (const auto& v : m_mesh->triangles) { turned(way.turn, v.p, q); for (int k = 0; k < 3; ++k) { low[k] = std::min(low[k], q[k]); high[k] = std::max(high[k], q[k]); } }
    shift[0] = -(double(low[0]) + high[0]) / 2;
    shift[1] = -(double(low[1]) + high[1]) / 2;
    shift[2] = -double(low[2]);
    return double(high[2]) - low[2];
}

// Vertical lines through the lying part. `true`: the surface there is so flat that it needs a support; the pairs are from below, a place that enters the part and one that leaves it by turns.
void PrintStudy::columns(const PrintWay& way, double cell, int& nx, int& ny, double low[3], std::vector<std::vector<std::pair<float, bool>>>& out) const {
    const auto& t = m_mesh->triangles;
    std::vector<std::array<float, 3>> p(t.size());
    double shift[3], size[2] = {0, 0};
    shiftOf(way, shift);
    for (size_t i = 0; i < t.size(); ++i) { float q[3]; turned(way.turn, t[i].p, q); for (int k = 0; k < 3; ++k) p[i][size_t(k)] = float(q[k] + shift[k]); size[0] = std::max(size[0], double(p[i][0])); size[1] = std::max(size[1], double(p[i][1])); }
    nx = std::max(1, int(std::ceil(size[0] * 2 / cell)));
    ny = std::max(1, int(std::ceil(size[1] * 2 / cell)));
    low[0] = -nx * cell / 2; low[1] = -ny * cell / 2; low[2] = 0;
    struct Hit { float z; bool up, steep; };
    std::vector<std::vector<Hit>> hits(size_t(nx) * size_t(ny));
    raster(p, low[0] + cell * 0.5003, low[1] + cell * 0.4996, cell, cell, nx, ny, [&](int x, int y, float z, bool up, size_t i) {
        bool steep = false;
        if (!up) {
            const auto &a = p[i], &b = p[i + 1], &c = p[i + 2];
            const float nx_ = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1]), ny_ = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2]), nz_ = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
            steep = -nz_ > kSteep * 1.001f * std::sqrt(nx_ * nx_ + ny_ * ny_ + nz_ * nz_);
        }
        hits[size_t(y) * size_t(nx) + size_t(x)].push_back({z, up, steep});
    });
    out.assign(hits.size(), {});
    for (size_t i = 0; i < hits.size(); ++i) {
        auto& row = hits[i];
        std::sort(row.begin(), row.end(), [](const Hit& a, const Hit& b) { return a.z < b.z; });
        int inside = 0;
        for (const auto& h : row) {
            const int before = inside;
            inside += h.up ? -1 : 1;
            if (before <= 0 && inside > 0) out[i].emplace_back(h.z, h.steep);
            else if (before > 0 && inside <= 0) out[i].emplace_back(h.z, false);
        }
        if (out[i].size() % 2) out[i].pop_back();
    }
}

void PrintStudy::findWays() {
    // The six sides, and the largest flat faces that the part could stand on
    std::vector<std::array<double, 3>> downs{{0, 0, -1}, {0, 0, 1}, {0, -1, 0}, {0, 1, 0}, {-1, 0, 0}, {1, 0, 0}};
    std::map<std::array<int, 4>, double> flats;
    const auto& t = m_mesh->triangles;
    double all = 0;
    for (size_t i = 0; i + 2 < t.size(); i += 3) {
        const float *a = t[i].p, *b = t[i + 1].p, *c = t[i + 2].p;
        const double n[3] = {double(b[1] - a[1]) * (c[2] - a[2]) - double(b[2] - a[2]) * (c[1] - a[1]), double(b[2] - a[2]) * (c[0] - a[0]) - double(b[0] - a[0]) * (c[2] - a[2]), double(b[0] - a[0]) * (c[1] - a[1]) - double(b[1] - a[1]) * (c[0] - a[0])};
        const double l = std::sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        if (!(l > 0)) continue;
        all += l / 2;
        flats[{int(std::lround(n[0] / l * 200)), int(std::lround(n[1] / l * 200)), int(std::lround(n[2] / l * 200)), int(t[i].id)}] += l / 2;
    }
    std::vector<std::pair<double, std::array<double, 3>>> large;
    for (const auto& [key, area] : flats) if (area > all * 0.03) { const double l = std::sqrt(double(key[0] * key[0] + key[1] * key[1] + key[2] * key[2])); large.push_back({area, {key[0] / l, key[1] / l, key[2] / l}}); }
    std::sort(large.begin(), large.end(), [](const auto& a, const auto& b) { return a.first > b.first; });
    for (const auto& [area, n] : large) {
        if (downs.size() >= 14) break;
        bool known = false;
        for (const auto& d : downs) known |= d[0] * n[0] + d[1] * n[1] + d[2] * n[2] > 0.996;
        if (!known) downs.push_back(n);
    }
    m_ways.resize(downs.size());
    std::atomic<size_t> next{0};
    const auto work = [&] { for (size_t i = next++; i < downs.size(); i = next++) { m_ways[i].key = int(i); m_ways[i].side = i < 6 ? int(i) : -1; measure(m_ways[i], downs[i].data()); } };
    std::vector<std::thread> crew;
    for (int i = 1; i < cores(); ++i) crew.emplace_back(work);
    work();
    for (auto& c : crew) c.join();
}
void PrintStudy::measure(PrintWay& w, const double down[3]) const {
    const double cell = std::max(std::cbrt(double(m_mesh->max[0] - m_mesh->min[0] + 1e-3f) * (m_mesh->max[1] - m_mesh->min[1] + 1e-3f) * (m_mesh->max[2] - m_mesh->min[2] + 1e-3f)) / 60, std::max(0.05, double(std::max({m_mesh->max[0] - m_mesh->min[0], m_mesh->max[1] - m_mesh->min[1], m_mesh->max[2] - m_mesh->min[2]})) / 600)); // a sheet has nearly no volume
    w.turn = turnFor(down);
    double shift[3], low[3], sum = 0, foot = 0;
    w.high = shiftOf(w, shift);
    int nx, ny;
    std::vector<std::vector<std::pair<float, bool>>> c;
    columns(w, cell, nx, ny, low, c);
    for (const auto& row : c) for (size_t k = 0; k < row.size(); k += 2) {
        const double under = k ? row[k - 1].first : 0;
        if (k == 0 && row[k].first < 0.15) foot += cell * cell;
        else if (row[k].second) sum += std::max(0., row[k].first - under) * cell * cell;
    }
    w.support = sum / 1000;
    w.contact = foot;
}
const PrintWay* PrintStudy::way(int key) const {
    for (const auto& w : m_ways) if (w.key == key) return &w;
    return nullptr;
}
int PrintStudy::lay(std::uint32_t face) {
    if (!m_grid) return -1;
    double sum[3] = {}, all = 0;
    for (const size_t i : facesOf({face}, false)) spots(&m_mesh->triangles[i], 1e9, [&](const double*, const double* n, double share) { for (int k = 0; k < 3; ++k) sum[k] += n[k] * share; all += share; });
    const double l = std::sqrt(sum[0] * sum[0] + sum[1] * sum[1] + sum[2] * sum[2]);
    if (!(l > all * 0.999) || !(all > 0)) return -1;
    for (double& v : sum) v /= l;
    int key = 0;
    for (const auto& w : m_ways) {
        if (-(w.turn[6] * sum[0] + w.turn[7] * sum[1] + w.turn[8] * sum[2]) > 0.99999) return w.key;
        key = std::max(key, w.key + 1);
    }
    PrintWay w;
    w.key = key;
    measure(w, sum);
    m_ways.push_back(w);
    if (m_solved) judge();
    return key;
}

std::shared_ptr<const Mesh> PrintStudy::lying(const PrintWay& way) const { return layMesh(*m_mesh, way.turn); }
std::shared_ptr<const Mesh> layMesh(const Mesh& mesh, const std::array<double, 9>& turn) {
    auto out = std::make_shared<Mesh>();
    out->triangles = mesh.triangles;
    out->segments = mesh.segments;
    out->bodies = mesh.bodies;
    float low[3] = {1e30f, 1e30f, 1e30f}, high[3] = {-1e30f, -1e30f, -1e30f}, q[3];
    for (auto& v : out->triangles) {
        turned(turn, v.p, q);
        for (int k = 0; k < 3; ++k) { v.p[k] = q[k]; low[k] = std::min(low[k], q[k]); high[k] = std::max(high[k], q[k]); }
        turned(turn, v.n, q);
        std::memcpy(v.n, q, sizeof q);
    }
    if (out->triangles.empty()) return out;
    const float shift[3] = {-(low[0] + high[0]) / 2, -(low[1] + high[1]) / 2, -low[2]};
    for (auto& v : out->triangles) for (int k = 0; k < 3; ++k) v.p[k] += shift[k];
    for (auto& s : out->segments) for (float* p : {s.a, s.b}) { turned(turn, p, q); for (int k = 0; k < 3; ++k) p[k] = q[k] + shift[k]; }
    for (int k = 0; k < 3; ++k) { out->min[k] = low[k] + shift[k]; out->max[k] = high[k] + shift[k]; }
    return out;
}

std::shared_ptr<const Mesh> PrintStudy::picture(const PrintWay& way, PrintShow show, bool supports, bool layers) const {
    if (!m_solved && show != PrintShow::Plain) show = PrintShow::Plain;
    const auto base = lying(way);
    auto out = std::make_shared<Mesh>();
    out->segments = base->segments;
    for (int k = 0; k < 3; ++k) { out->min[k] = base->min[k]; out->max[k] = base->max[k]; }
    static const float kRamp[5][3] = {{0.17f, 0.44f, 0.84f}, {0.15f, 0.71f, 0.65f}, {0.48f, 0.76f, 0.26f}, {0.95f, 0.76f, 0.11f}, {0.89f, 0.25f, 0.12f}};
    constexpr int kBands = 20;
    struct Spot { float p[3], n[3], v, back[3]; };
    std::vector<std::vector<TriVertex>> bands(kBands + 4); // the colours, the supports, what is held, where the force is, its arrow
    const Grid& g = *m_grid;
    std::vector<float> value;
    float top = 1, stretch = 0, whole = 1; // the highest value, how far the bend is drawn, and the value of the last colour
    if (show == PrintShow::Bend) {
        value.resize(g.move.size());
        for (size_t i = 0; i < value.size(); ++i) value[i] = std::sqrt(g.move[i][0] * g.move[i][0] + g.move[i][1] * g.move[i][1] + g.move[i][2] * g.move[i][2]);
        top = *std::max_element(value.begin(), value.end());
        const float real = float(m_setup.force / printMaterials()[size_t(m_setup.material)].stiff), limit = float(bendScale()); // mm for a value
        whole = real > 0 ? limit / real : 1;
        // Far more than it really bends, else nobody would see it, but more for a larger force
        stretch = top > 0 ? std::max(real, limit * 4 * std::cbrt(std::min(1.f, top * real / limit)) / top) : 0;
    } else if (show != PrintShow::Plain) {
        value = load(way);
        auto sorted = value;
        const size_t skip = std::min(sorted.size() - 1, 2 + sorted.size() / 1000);
        std::nth_element(sorted.begin(), sorted.begin() + long(skip), sorted.end(), std::greater<float>());
        top = sorted[skip];
    }
    if (!(top > 0)) top = 1;
    const bool breaks = show == PrintShow::Weak && top >= 1;
    if (show == PrintShow::Weak) whole = breaks ? std::max(1 / 0.7f, 1e-6f) : top; // where it breaks, or else where it would first
    const auto sample = [&](Spot& s, const float* own) { // from the corners of its box; those outside the part do not count
        const double q[3] = {own[0], own[1], own[2]};
        int c[3];
        g.cellAt(q, c);
        double v = 0, sum = 0, u[3] = {};
        for (int near = 0; near < 7 && sum < 1e-3; ++near) {
            static const int kSides[7][3] = {{0, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
            const int x = c[0] + kSides[near][0], y = c[1] + kSides[near][1], z = c[2] + kSides[near][2];
            if (!g.in(x, y, z)) continue;
            for (int i = 0; i < 8; ++i) {
                const int at = g.node[size_t(g.corner(x + (i & 1), y + (i >> 1 & 1), z + (i >> 2)))];
                if (at < 0) continue;
                double w = 1;
                const int cell[3] = {x, y, z};
                for (int k = 0; k < 3; ++k) { const double f = std::clamp((q[k] - g.low[k]) / g.h[k] - cell[k], 0., 1.); w *= i >> k & 1 ? f : 1 - f; }
                v += w * value[size_t(at)];
                for (int k = 0; k < 3; ++k) u[k] += w * g.move[size_t(at)][size_t(k)];
                sum += w;
            }
        }
        s.v = sum > 0 ? float(show == PrintShow::Weak ? std::clamp(v / sum / whole, 0., 1.) : std::sqrt(std::clamp(v / sum / whole, 0., 1.))) : 0;
        if (stretch > 0 && sum > 0) { const float m[3] = {float(u[0] / sum), float(u[1] / sum), float(u[2] / sum)}; float t[3]; turned(way.turn, m, t); for (int k = 0; k < 3; ++k) s.p[k] += t[k] * stretch; }
    };
    const auto give = [&](const Spot& a, const Spot& b, const Spot& c, size_t band, std::uint32_t id) {
        for (const Spot* s : {&a, &b, &c}) { TriVertex v{}; std::memcpy(v.p, s->p, sizeof v.p); std::memcpy(v.n, s->n, sizeof v.n); v.id = id; bands[band].push_back(v); }
    };
    const auto mix = [](const Spot& a, const Spot& b, float f) { Spot m; for (int k = 0; k < 3; ++k) { m.p[k] = a.p[k] + (b.p[k] - a.p[k]) * f; m.n[k] = a.n[k] + (b.n[k] - a.n[k]) * f; m.back[k] = a.back[k] + (b.back[k] - a.back[k]) * f; } m.v = a.v + (b.v - a.v) * f; return m; };
    const std::vector<float> limits = [&] { std::vector<float> l; if (show == PrintShow::Weak) l = {0.7f}; else for (int i = 1; i < kBands; ++i) l.push_back(float(i) / kBands); return l; }();
    const float longest = float(std::max({g.h[0], g.h[1], g.h[2]}) * 1.5);
    const auto& own = m_mesh->triangles;
    std::vector<std::array<Spot, 3>> stack;
    std::vector<Spot> poly, low, high;
    if (show == PrintShow::Plain) {
        std::vector<int> role(own.size() / 3, 0);
        for (const size_t i : facesOf(m_setup.fixed, false)) role[i / 3] = kBands + 1;
        for (const size_t i : facesOf(m_setup.loaded, true)) role[i / 3] = kBands + 2;
        for (size_t i = 0; i + 2 < own.size(); i += 3) bands[size_t(role[i / 3])].insert(bands[size_t(role[i / 3])].end(), base->triangles.begin() + long(i), base->triangles.begin() + long(i) + 3);
    }
    else for (size_t i = 0; i + 2 < own.size(); i += 3) {
        std::array<Spot, 3> first;
        for (size_t k = 0; k < 3; ++k) { std::memcpy(first[k].p, base->triangles[i + k].p, sizeof first[k].p); std::memcpy(first[k].n, base->triangles[i + k].n, sizeof first[k].n); std::memcpy(first[k].back, own[i + k].p, sizeof first[k].back); first[k].v = 0; }
        stack.assign(1, first);
        while (!stack.empty()) { // sides that are too long are halved; the neighbour does the same, so no gap opens
            const auto t = stack.back();
            stack.pop_back();
            int side = -1;
            float far = longest * longest;
            for (int k = 0; k < 3; ++k) {
                const Spot &a = t[size_t(k)], &b = t[size_t((k + 1) % 3)];
                const float l = (a.back[0] - b.back[0]) * (a.back[0] - b.back[0]) + (a.back[1] - b.back[1]) * (a.back[1] - b.back[1]) + (a.back[2] - b.back[2]) * (a.back[2] - b.back[2]);
                if (l > far) { far = l; side = k; }
            }
            if (side >= 0) { const Spot &a = t[size_t(side)], &b = t[size_t((side + 1) % 3)], &c = t[size_t((side + 2) % 3)], m = mix(a, b, 0.5f); stack.push_back({a, m, c}); stack.push_back({m, b, c}); continue; }
            poly.assign(t.begin(), t.end());
            for (auto& s : poly) sample(s, s.back);
            for (size_t l = 0; l <= limits.size() && !poly.empty(); ++l) { // cut along the borders of the colours
                low.clear(); high.clear();
                if (l == limits.size()) low = poly;
                else for (size_t k = 0; k < poly.size(); ++k) {
                    const Spot &a = poly[k], &b = poly[(k + 1) % poly.size()];
                    (a.v <= limits[l] ? low : high).push_back(a);
                    if ((a.v <= limits[l]) != (b.v <= limits[l])) { const Spot m = mix(a, b, (limits[l] - a.v) / (b.v - a.v)); low.push_back(m); high.push_back(m); }
                }
                for (size_t k = 2; k < low.size(); ++k) give(low[0], low[k - 1], low[k], show == PrintShow::Weak ? (l ? (breaks ? kBands - 1 : kBands * 3 / 4) : 0) : l, own[i].id);
                poly.swap(high);
            }
        }
    }
    if (stretch > 0) out->segments.clear(); // they would stay behind
    { // where the force pushes
        double at[3] = {}, area = 0;
        for (const size_t i : facesOf(m_setup.loaded, true)) spots(&base->triangles[i], 1e9, [&](const double* p, const double*, double share) { for (int k = 0; k < 3; ++k) at[k] += p[k] * share; area += share; });
        const float to[3] = {float(m_setup.way[0]), float(m_setup.way[1]), float(m_setup.way[2])};
        float d[3];
        turned(way.turn, to, d);
        const double l = std::sqrt(double(d[0]) * d[0] + double(d[1]) * d[1] + double(d[2]) * d[2]);
        if (area > 0 && l > 0) {
            for (int k = 0; k < 3; ++k) { d[k] = float(d[k] / l); at[k] /= area; }
            const float size = std::max({out->max[0] - out->min[0], out->max[1] - out->min[1], out->max[2] - out->min[2]}) * 0.42f; // seen also below a part that stands on its head
            // It ends on the face when it pushes on it, and begins there when it pulls
            double facing = 0;
            for (const size_t i : facesOf(m_setup.loaded, true)) spots(&base->triangles[i], 1e9, [&](const double*, const double* n, double share) { facing += (n[0] * d[0] + n[1] * d[1] + n[2] * d[2]) * share; });
            const float back = facing > 0.3 * area ? 0 : size;
            float u[3] = {d[1], -d[0], 0};
            if (std::abs(d[2]) > 0.9f) { u[0] = 0; u[1] = d[2]; u[2] = -d[1]; }
            const float ul = std::sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2]);
            for (float& x : u) x /= ul;
            const float w[3] = {d[1] * u[2] - d[2] * u[1], d[2] * u[0] - d[0] * u[2], d[0] * u[1] - d[1] * u[0]};
            constexpr int kSides = 20;
            // along the arrow, its radius: a stick with a tip
            const float line[5][2] = {{0, 0}, {0, 0.04f}, {0.68f, 0.04f}, {0.68f, 0.11f}, {1, 0}};
            for (int part = 0; part < 4; ++part) for (int i = 0; i < kSides; ++i) {
                const auto corner = [&](int row, int step) {
                    TriVertex v{};
                    const float a = float(step) * 6.2831853f / kSides, c = std::cos(a), s = std::sin(a);
                    const float x = line[row][0] * size - back, r = line[row][1] * size;
                    const float up = line[part + 1][0] - line[part][0], out_ = line[part][1] - line[part + 1][1], n = std::sqrt(up * up + out_ * out_);
                    for (int k = 0; k < 3; ++k) { const float side = u[k] * c + w[k] * s; v.p[k] = float(at[k]) + d[k] * x + side * r; v.n[k] = (side * up + d[k] * out_) / n; }
                    return v;
                };
                const TriVertex a = corner(part, i), b = corner(part, i + 1), c = corner(part + 1, i + 1), e = corner(part + 1, i);
                for (const auto& v : {a, b, c, a, c, e}) { bands[kBands + 3].push_back(v); for (int k = 0; k < 3; ++k) { out->min[k] = std::min(out->min[k], v.p[k]); out->max[k] = std::max(out->max[k], v.p[k]); } }
            }
        }
    }
    if (supports) {
        const double cell = std::max(std::sqrt(double(base->max[0] - base->min[0]) * (base->max[1] - base->min[1])) / 45, 0.2);
        int nx, ny;
        double at[3];
        std::vector<std::vector<std::pair<float, bool>>> c;
        columns(way, cell, nx, ny, at, c);
        const auto spans = [&](int x, int y) {
            std::vector<std::pair<float, float>> s;
            if (x < 0 || y < 0 || x >= nx || y >= ny) return s;
            const auto& row = c[size_t(y) * size_t(nx) + size_t(x)];
            for (size_t k = 0; k < row.size(); k += 2) if (row[k].second) { const float from = k ? row[k - 1].first : 0; if (row[k].first - from > 0.15f) s.emplace_back(from, row[k].first); }
            return s;
        };
        const auto wall = [&](const std::array<std::array<float, 3>, 4>& q, float a, float b, float n) {
            for (const int k : {0, 1, 2, 0, 2, 3}) { TriVertex v{}; for (size_t i = 0; i < 3; ++i) v.p[i] = q[size_t(k)][i]; v.n[0] = a; v.n[1] = b; v.n[2] = n; bands[kBands].push_back(v); }
        };
        // Thin walls along one direction, as a slicer makes them
        for (int y = 0; y < ny; ++y) for (int x = 0; x < nx; ++x) for (const auto& [from, to] : spans(x, y)) {
            const float x0 = float(at[0] + x * cell), x1 = x0 + float(cell), y0 = float(at[1] + (y + 0.35) * cell), y1 = float(at[1] + (y + 0.65) * cell);
            wall({{{x0, y0, from}, {x1, y0, from}, {x1, y0, to}, {x0, y0, to}}}, 0, -1, 0);
            wall({{{x1, y1, from}, {x0, y1, from}, {x0, y1, to}, {x1, y1, to}}}, 0, 1, 0);
            const auto beside = [&](int o) { for (const auto& s : spans(o, y)) if (s.first < to && s.second > from) return true; return false; };
            if (!beside(x - 1)) wall({{{x0, y1, from}, {x0, y0, from}, {x0, y0, to}, {x0, y1, to}}}, -1, 0, 0);
            if (!beside(x + 1)) wall({{{x1, y0, from}, {x1, y1, from}, {x1, y1, to}, {x1, y0, to}}}, 1, 0, 0);
        }
    }
    if (layers && stretch == 0) { // not all of them: lines closer than that would only be grey
        const double high_ = base->max[2], step = m_setup.layer * std::max(1., std::ceil(high_ / m_setup.layer / 60));
        for (size_t i = 0; i + 2 < base->triangles.size(); i += 3) {
            const TriVertex* v = &base->triangles[i];
            const float zs[3] = {v[0].p[2], v[1].p[2], v[2].p[2]};
            const float lo = std::min({zs[0], zs[1], zs[2]}), hi = std::max({zs[0], zs[1], zs[2]});
            for (int l = int(std::floor(lo / step - 0.5)) + 1; (l + 0.5) * step < hi; ++l) {
                const float z = float((l + 0.5) * step);
                Segment s{};
                int found = 0;
                for (int k = 0; k < 3 && found < 2; ++k) {
                    const TriVertex &a = v[k], &b = v[(k + 1) % 3];
                    if ((a.p[2] <= z) == (b.p[2] <= z)) continue;
                    const float f = (z - a.p[2]) / (b.p[2] - a.p[2]);
                    float* to = found++ ? s.b : s.a;
                    for (int c = 0; c < 3; ++c) to[c] = a.p[c] + (b.p[c] - a.p[c]) * f;
                }
                if (found == 2) out->segments.push_back(s);
            }
        }
    }
    for (size_t b = 0; b < bands.size(); ++b) {
        if (bands[b].empty()) continue;
        MeshBody body;
        body.first = int(out->triangles.size());
        body.count = int(bands[b].size());
        body.paint.material = Material::Plastic;
        static const float kOther[4][3] = {{0.80f, 0.70f, 0.50f}, {0.25f, 0.52f, 0.86f}, {0.95f, 0.60f, 0.20f}, {0.86f, 0.20f, 0.18f}};
        if (b >= size_t(kBands)) std::memcpy(body.paint.color, kOther[b - kBands], sizeof body.paint.color);
        else if (show == PrintShow::Plain || (show == PrintShow::Weak && b == 0)) { const float c[3] = {0.72f, 0.75f, 0.78f}; std::memcpy(body.paint.color, c, sizeof c); }
        else { const float f = std::min(3.9999f, float(b) / (kBands - 1) * 4); const int i = int(f); for (int k = 0; k < 3; ++k) body.paint.color[k] = kRamp[i][k] + (kRamp[i + 1][k] - kRamp[i][k]) * (f - float(i)); }
        out->triangles.insert(out->triangles.end(), bands[b].begin(), bands[b].end());
        out->bodies.push_back(body);
    }
    if (!out->bodies.empty()) out->bodies[0].lines = int(out->segments.size());
    return out;
}

} // namespace tabcad
