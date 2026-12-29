#include "Trace.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <tuple>

namespace tabcad {
namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr size_t kMostCurves = 2900; // an SVG with more is not drawn, see Svg.cpp
constexpr size_t kMostPoints = 400'000; // of all outlines; a picture with more is only texture, and would take hundreds of MB

struct Field { // the ink of every pixel, with an empty border
    int w, h;
    std::vector<float> v;
    float& at(int x, int y) { return v[size_t(y) * size_t(w) + size_t(x)]; }
};
Field inkOf(const std::uint8_t* rgba, int width, int height, TraceOptions::Shape shape) {
    Field f{width + 2, height + 2, std::vector<float>(size_t(width + 2) * size_t(height + 2))};
    for (int y = 0; y < height; ++y) for (int x = 0; x < width; ++x) {
        const std::uint8_t* p = rgba + (size_t(y) * size_t(width) + size_t(x)) * 4;
        const float grey = 0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2], a = p[3] / 255.f;
        f.at(x + 1, y + 1) = shape == TraceOptions::Solid ? p[3] : shape == TraceOptions::Dark ? (255 - grey) * a : grey * a; // what is transparent has none
    }
    return f;
}
void draw(Field& f, const TraceOptions::Stroke& s) {
    const float ink = s.erase ? 0.f : 255.f;
    const double r = std::clamp(s.radius, 0.5, 1000.);
    for (size_t i = 0; i < s.at.size(); ++i) {
        const Dot a = s.at[i ? i - 1 : 0], b = s.at[i], d = b - a;
        const double l = dot(d, d);
        const int x0 = int(std::clamp(std::min(a.x, b.x) - r, 0., double(f.w))), x1 = int(std::clamp(std::max(a.x, b.x) + r + 1, 0., double(f.w - 2)));
        const int y0 = int(std::clamp(std::min(a.y, b.y) - r, 0., double(f.h))), y1 = int(std::clamp(std::max(a.y, b.y) + r + 1, 0., double(f.h - 2)));
        for (int y = y0; y < y1; ++y) for (int x = x0; x < x1; ++x) {
            const Dot p{x + 0.5, y + 0.5};
            const double t = l > 0 ? std::clamp(dot(p - a, d) / l, 0., 1.) : 0;
            const float cover = float(std::clamp(r + 0.5 - size(p - (a + d * t)), 0., 1.)); // a soft edge
            float& v = f.at(x + 1, y + 1);
            v += (ink - v) * cover;
        }
    }
}
void blur(Field& f, double sigma) {
    const int n = int(std::ceil(sigma * 2.5));
    std::vector<float> k(size_t(n) + 1);
    float all = 0;
    for (int i = 0; i <= n; ++i) { k[size_t(i)] = float(std::exp(-0.5 * i * i / (sigma * sigma))); all += k[size_t(i)] * (i ? 2 : 1); }
    for (float& v : k) v /= all;
    std::vector<float> row(size_t(std::max(f.w, f.h)));
    const auto pass = [&](int count, const auto& at) {
        for (int i = 0; i < count; ++i) row[size_t(i)] = at(i);
        for (int i = 0; i < count; ++i) {
            float v = row[size_t(i)] * k[0];
            for (int j = 1; j <= n; ++j) v += k[size_t(j)] * ((i >= j ? row[size_t(i - j)] : 0) + (i + j < count ? row[size_t(i + j)] : 0));
            at(i) = v;
        }
    };
    for (int y = 0; y < f.h; ++y) pass(f.w, [&](int i) -> float& { return f.at(i, y); });
    // Many columns at once: one after the other would wait for the memory all the time
    std::vector<float> out(f.v.size());
    for (int y = 0; y < f.h; ++y) {
        float* to = &out[size_t(y) * size_t(f.w)];
        for (int j = -n; j <= n; ++j) {
            if (y + j < 0 || y + j >= f.h) continue;
            const float* from = &f.v[size_t(y + j) * size_t(f.w)];
            const float by = k[size_t(std::abs(j))];
            for (int x = 0; x < f.w; ++x) to[x] += from[x] * by;
        }
    }
    f.v.swap(out);
}
// The level that parts the pixels best into two kinds (Otsu)
double bestLevel(const Field& f, int x0, int y0, int x1, int y1) {
    std::vector<double> count(256);
    for (int y = y0; y < y1; ++y) for (int x = x0; x < x1; ++x) count[size_t(std::clamp(int(f.v[size_t(y) * size_t(f.w) + size_t(x)]), 0, 255))] += 1;
    double all = 0, sum = 0, below = 0, sumBelow = 0, best = -1;
    int from = 127, to = 127;
    for (int i = 0; i < 256; ++i) { all += count[size_t(i)]; sum += i * count[size_t(i)]; }
    for (int i = 0; i < 255; ++i) {
        below += count[size_t(i)];
        sumBelow += i * count[size_t(i)];
        if (below <= 0 || below >= all) continue;
        const double m = sumBelow / below - (sum - sumBelow) / (all - below), score = below * (all - below) * m * m;
        if (score > best * (1 + 1e-9)) { best = score; from = to = i; } else if (score >= best * (1 - 1e-9)) to = i; // between two colours every level is as good
    }
    return std::clamp((from + to) / 2. + 0.5, 1., 254.);
}
// Whether the edges jump from pixel to pixel. A slanting one is then a staircase, and nobody may take its steps for corners.
bool stepped(const Field& f, float level) {
    double jump = 0, up = 0, down = 0;
    size_t edges = 0, above = 0;
    for (int y = 1; y + 1 < f.h; ++y) for (int x = 1; x + 1 < f.w; ++x) {
        const size_t i = size_t(y) * size_t(f.w) + size_t(x);
        const float a = f.v[i];
        if (a > level) { up += a; ++above; } else down += a;
        for (const float b : {f.v[i + 1], f.v[i + size_t(f.w)]}) if ((a > level) != (b > level)) { jump += std::abs(a - b); ++edges; }
    }
    const size_t all = size_t(f.w - 2) * size_t(f.h - 2);
    return edges && above < all && jump / double(edges) > 0.9 * (up / double(above) - down / double(all - above));
}
// How thick the ink or the gap beside this outline is where it is thin: what is allowed for a thick stroke would ruin a thin one
double roomOf(const Field& f, const std::vector<Dot>& ring, float level, double most) {
    const int n = int(ring.size()), step = std::max(1, n / 400);
    std::vector<double> found;
    for (int i = 0; i < n; i += step) {
        const Dot d = ring[size_t((i + 2) % n)] - ring[size_t((i + n - 2) % n)];
        const double l = size(d);
        if (l < 1e-6) continue;
        double least = most;
        for (const double side : {1., -1.}) {
            const Dot u{-d.y / l * side, d.x / l * side};
            int first = -1;
            for (double t = 0.75; t < least; t += 0.5) {
                const Dot p = ring[size_t(i)] + u * t;
                const int x = int(std::floor(p.x)) + 1, y = int(std::floor(p.y)) + 1;
                if (x < 0 || y < 0 || x >= f.w || y >= f.h) break;
                const int in = f.v[size_t(y) * size_t(f.w) + size_t(x)] > level;
                if (first < 0) first = in; else if (in != first) { least = t; break; }
            }
        }
        found.push_back(least);
    }
    if (found.empty()) return most;
    const auto at = found.begin() + std::ptrdiff_t(found.size() / 5);
    std::nth_element(found.begin(), at, found.end());
    return *at;
}
// Closed lines around what has more ink than `level`
std::vector<std::vector<Dot>> ringsOf(const Field& f, float level) {
    const size_t w = size_t(f.w);
    std::vector<int> next(f.v.size() * 2, -1); // for each side between two pixels: the one where the line goes on
    const auto value = [&](size_t i) { return f.v[i]; };
    for (int y = 0; y + 1 < f.h; ++y) for (int x = 0; x + 1 < f.w; ++x) {
        const size_t i = size_t(y) * w + size_t(x), c[4] = {i, i + 1, i + w + 1, i + w};
        const bool in[4] = {value(c[0]) > level, value(c[1]) > level, value(c[2]) > level, value(c[3]) > level};
        const int many = in[0] + in[1] + in[2] + in[3];
        if (many == 0 || many == 4) continue;
        const size_t side[4] = {i * 2, (i + 1) * 2 + 1, (i + w) * 2, i * 2 + 1};
        const bool leaves[4] = {in[0] && !in[1], in[1] && !in[2], in[2] && !in[3], in[3] && !in[0]};
        const bool enters[4] = {!in[0] && in[1], !in[1] && in[2], !in[2] && in[3], !in[3] && in[0]};
        const bool cross = many == 2 && in[0] == in[2];
        const bool middle = cross && value(c[0]) + value(c[1]) + value(c[2]) + value(c[3]) > 4 * level;
        for (int a = 0; a < 4; ++a) if (leaves[a]) {
            int b = (a + 1) % 4;
            if (cross) { if (!middle) b = (a + 3) % 4; }
            else while (!enters[b]) b = (b + 1) % 4;
            next[side[a]] = int(side[b]);
        }
    }
    std::vector<std::vector<Dot>> rings;
    for (size_t start = 0; start < next.size(); ++start) {
        if (next[start] < 0) continue;
        std::vector<Dot> ring;
        for (int s = int(start); s >= 0 && next[size_t(s)] >= 0;) {
            const size_t i = size_t(s) / 2, j = s % 2 ? i + w : i + 1;
            const double a = value(i), b = value(j), t = std::clamp((double(level) - a) / (b - a), 0.001, 0.999);
            ring.push_back(Dot{double(i % w) - 0.5, double(i / w) - 0.5} + (s % 2 ? Dot{0, t} : Dot{t, 0}));
            const int to = next[size_t(s)];
            next[size_t(s)] = -1;
            s = to;
        }
        if (ring.size() > 3) rings.push_back(std::move(ring));
    }
    return rings;
}
double areaOf(const std::vector<Dot>& p) { double a = 0; for (size_t i = 0; i < p.size(); ++i) a += cross(p[i] - p[0], p[(i + 1) % p.size()] - p[0]) / 2; return a; }

// ---- One closed line as straight lines and arcs. Which ones they are is chosen for the whole outline at once: each piece costs
// something, and so does every point that is beside it. So a straight side stays one line, corners stay sharp, and an arc is only
// where the picture is round.
class Shaper {
public:
    Shaper(const std::vector<Dot>& ring, double smooth, double off) : m_n(int(ring.size())), m_off(off), m_smooth(smooth) {
        // Twice around, so that every stretch is a row of points
        for (const Dot& p : ring) m_middle = m_middle + p * (1. / m_n);
        m_p.reserve(ring.size() * 2 + 1);
        m_sum.resize(ring.size() * 2 + 2);
        for (int i = 0; i <= 2 * m_n; ++i) {
            const Dot p = ring[size_t(i % m_n)] - m_middle;
            m_p.push_back(p);
            const double z = dot(p, p), v[kSums] = {p.x, p.y, p.x * p.x, p.x * p.y, p.y * p.y, z, z * p.x, z * p.y, z * z};
            for (int k = 0; k < kSums; ++k) m_sum[size_t(i) + 1][size_t(k)] = m_sum[size_t(i)][size_t(k)] + v[k];
        }
    }
    // Finds the pieces. `square`: most of the picture is lines in two directions, so that something small and round is hardly meant to be round.
    void find(bool square) {
        m_square = square;
        m_circle = {};
        m_at.clear();
        Piece whole = arcOf(0, m_n);
        if (whole.cost < kNever && whole.off > 0.6 * m_smooth) whole.cost = kNever;
        std::vector<int> at = corners();
        if (at.size() >= 2) at = chosen(at);
        double cost = 0;
        for (size_t i = 0; i < at.size(); ++i) cost += between(at, i).cost;
        if (at.size() < 2 || whole.cost < cost) {
            m_circle = whole;
            return;
        }
        for (int round = 0; round < 2; ++round) refine(at);
        m_at = std::move(at);
    }
    // Direction from 0 to 90 degrees and length of every line, and the length of all pieces
    void lines(std::vector<std::pair<double, double>>& out, double& all) const {
        if (m_at.empty()) { if (m_circle.cost < kNever) all += 2 * kPi * m_circle.r; return; }
        for (size_t i = 0; i < m_at.size(); ++i) {
            const Piece p = between(m_at, i);
            const double l = size(at(m_at[(i + 1) % m_at.size()]) - at(m_at[i]));
            all += l;
            if (!p.round && p.cost < kNever) out.push_back({std::fmod(std::atan2(p.u.y, p.u.x) + 2 * kPi, kPi / 2), l});
        }
    }
    // `main`: the direction that many lines of the picture share, or less than 0. A line that is nearly like that is meant to be so.
    FreePath path(double main) const {
        FreePath out;
        out.closed = true;
        if (m_at.size() >= 2) join(m_at, out, main);
        else if (m_circle.cost < kNever) { const Dot c = m_circle.c + m_middle; out.pieces = {{CurveKind::Circle, c, c, c, m_circle.r, true}}; }
        return out;
    }
    size_t count() const { return m_at.empty() ? m_circle.cost < kNever : m_at.size(); }
private:
    static constexpr int kSums = 9;
    static constexpr double kNever = 1e18, kLine = 9, kArc = 13; // a line has two numbers, an arc three and is the less likely
    struct Piece { bool round = false; double cost = kNever, off = 0; Dot a, u; Dot c; double r = 0; bool left = true; }; // a line through a along u, or an arc

    Dot at(int i) const { return m_p[size_t(i)]; }
    void sums(int i, int j, double v[kSums]) const { for (int k = 0; k < kSums; ++k) v[k] = m_sum[size_t(j) + 1][size_t(k)] - m_sum[size_t(i)][size_t(k)]; }
    // The points right at the ends belong to a corner that the picture has made round
    void trimmed(int& i, int& j) const { const int most = j - i >= 8 ? 2 : j - i >= 4 ? 1 : 0; i += most; j -= most; }
    double missed(double off) const { const double d = std::max(0., off - 0.6) / m_off; return d * d; } // but they may not be far away
    Piece lineOf(int i, int j) const {
        Piece out;
        const int from = i, to = j;
        trimmed(i, j);
        double v[kSums];
        sums(i, j, v);
        const double n = j - i + 1, x = v[0] / n, y = v[1] / n, xx = v[2] / n - x * x, xy = v[3] / n - x * y, yy = v[4] / n - y * y;
        const double half = (xx + yy) / 2, root = std::sqrt((xx - yy) * (xx - yy) / 4 + xy * xy), off = std::max(0., half - root);
        out.off = std::sqrt(off);
        if (out.off > 0.8 * m_smooth) return out;
        const double angle = 0.5 * std::atan2(2 * xy, xx - yy);
        out.a = {x, y};
        out.u = {std::cos(angle), std::sin(angle)};
        if (dot(out.u, at(to) - at(from)) < 0) out.u = out.u * -1;
        out.cost = kLine + off * n / (m_off * m_off);
        if (to - from > 3) out.cost += missed(std::abs(cross(out.u, at(from) - out.a))) + missed(std::abs(cross(out.u, at(to) - out.a)));
        return out;
    }
    Piece arcOf(int i, int j) const {
        Piece out;
        if (j - i < 6) return out;
        const int from = i, to = j;
        if (j - i < m_n) trimmed(i, j);
        double v[kSums];
        sums(i, j, v);
        // z = 2ax + 2by + c by least squares, all around the mean
        const double n = j - i + 1, x = v[0] / n, y = v[1] / n, z = v[5] / n, xx = v[2] / n - x * x, xy = v[3] / n - x * y, yy = v[4] / n - y * y;
        const double zx = v[6] / n - z * x, zy = v[7] / n - z * y, zz = v[8] / n - z * z, det = xx * yy - xy * xy;
        if (!(det > 1e-9 * (xx + yy) * (xx + yy))) return out;
        const double a = (zx * yy - zy * xy) / det / 2, b = (zy * xx - zx * xy) / det / 2, r2 = z - 2 * a * x - 2 * b * y + a * a + b * b;
        if (!(r2 > 0.2)) return out;
        out.r = std::sqrt(r2);
        out.c = {a, b};
        const double off = std::max(0., zz - 2 * a * zx - 2 * b * zy) / (4 * r2);
        out.off = std::sqrt(off);
        if (out.off > 0.6 * m_smooth || out.r > 1e4) return out;
        out.round = true;
        const Dot m = at((from + to) / 2);
        out.left = cross(m - at(from), at(to) - m) > 0;
        if (to - from < m_n) {
            const double chord = size(at(to) - at(from)), far = std::abs(cross(m - at(from), at(to) - at(from))) / std::max(chord, 1e-9);
            if (far < 0.45 * m_smooth && chord > 2 * far) return out; // as good as straight
            const Dot p = at(from) - out.c, q = at(to) - out.c;
            double turn = std::atan2(cross(p, q), dot(p, q)) * (out.left ? 1 : -1);
            if (turn <= 0) turn += 2 * kPi;
            if (turn > 1.9 * kPi || turn * out.r > 2 * (to - from + 2)) return out; // the other way round
        }
        out.cost = (m_square && out.r < 5 * m_smooth ? 3 * kArc : kArc) + off * n / (m_off * m_off);
        if (to - from < m_n) out.cost += missed(std::abs(size(at(from) - out.c) - out.r)) + missed(std::abs(size(at(to) - out.c) - out.r));
        return out;
    }
    Piece best(int i, int j) const { const Piece l = lineOf(i, j), a = arcOf(i, j); return a.cost < l.cost ? a : l; }
    Piece between(const std::vector<int>& p, size_t i) const { const int a = p[i], b = p[(i + 1) % p.size()]; return best(a, b > a ? b : b + m_n); }

    // Places where a piece may end: the corners of a polygon that follows the ring closely
    std::vector<int> corners() const {
        int far = 0, first = 0;
        for (int i = 0; i < m_n; ++i) if (dot(at(i), at(i)) > dot(at(first), at(first))) first = i; // the farthest from the middle is a corner, if there is one
        for (int i = 0; i < m_n; ++i) if (size(at(i) - at(first)) > size(at(far) - at(first))) far = i;
        if (far == first) return {};
        for (double close = std::max(0.25, 0.25 * m_smooth); ; close *= 1.5) {
            std::vector<char> kept(size_t(m_n), 0);
            kept[size_t(first)] = kept[size_t(far)] = 1;
            const int second = far > first ? far : far + m_n;
            std::vector<std::pair<int, int>> todo{{first, second}, {second, first + m_n}};
            size_t count = 2;
            while (!todo.empty()) {
                const auto [a, b] = todo.back();
                todo.pop_back();
                const Dot d = at(b) - at(a);
                const double l = std::max(size(d), 1e-9);
                double most = close;
                int where = -1;
                for (int i = a + 1; i < b; ++i) if (const double o = std::abs(cross(d, at(i) - at(a))) / l; o > most) { most = o; where = i; }
                if (where < 0) continue;
                kept[size_t(where % m_n)] = 1;
                ++count;
                todo.push_back({a, where});
                todo.push_back({where, b});
            }
            if (count > 700) continue;
            std::vector<int> out;
            for (int i = 0; i < m_n; ++i) if (kept[size_t((first + i) % m_n)]) out.push_back((first + i) % m_n);
            return out;
        }
    }
    std::vector<int> chosen(const std::vector<int>& places) const { // the cheapest way around, from the first place back to it
        const size_t n = places.size();
        std::vector<int> at(n + 1);
        for (size_t i = 0; i < n; ++i) at[i] = places[i] < places[0] ? places[i] + m_n : places[i];
        at[n] = places[0] + m_n;
        std::vector<double> cost(n + 1, kNever);
        std::vector<size_t> from(n + 1, 0);
        cost[0] = 0;
        for (size_t j = 1; j <= n; ++j) for (size_t i = j; i-- > 0;) {
            if (i == 0 && j == n) continue;
            const double c = cost[i] + (cost[i] + kLine < cost[j] ? best(at[i], at[j]).cost : kNever);
            if (c < cost[j]) { cost[j] = c; from[j] = i; }
        }
        if (cost[n] >= kNever) return places;
        std::vector<int> out;
        for (size_t j = n; j > 0; j = from[j]) out.push_back(at[from[j]] % m_n);
        std::reverse(out.begin(), out.end());
        // The place where it began need not be an end
        if (out.size() > 2) {
            const int last = out.back(), first = out[0], next = out[1];
            const auto up = [&](int a, int b) { return b > a ? b : b + m_n; };
            if (best(last, up(last, next)).cost < best(last, up(last, first)).cost + best(first, up(first, next)).cost) out.erase(out.begin());
        }
        return out;
    }
    void refine(std::vector<int>& at) const { // every end where the two pieces beside it fit best
        const size_t n = at.size();
        if (n < 2) return;
        for (size_t i = 0; i < n; ++i) {
            const int before = at[(i + n - 1) % n], to = at[i], after = at[(i + 1) % n];
            const int a = before, m = to > a ? to : to + m_n, b0 = after > (m % m_n) ? m + (after - m % m_n) : m + (after - m % m_n) + m_n;
            double least = kNever;
            int good = m;
            for (int k = std::max(a + 2, m - 14); k <= std::min(b0 - 2, m + 14); ++k) {
                if (b0 > 2 * m_n) break;
                const double c = best(a, k).cost + best(k, b0).cost + 1e-6 * std::abs(k - m);
                if (c < least) { least = c; good = k; }
            }
            at[i] = good % m_n;
        }
    }
    static double turnOf(Dot u, Dot v) { return std::abs(std::atan2(cross(u, v), dot(u, v))) * 180 / kPi; }
    static Dot unit(Dot d) { const double l = size(d); return l > 0 ? d * (1 / l) : Dot{1, 0}; }
    static Dot tangent(const Piece& p, Dot q) { if (!p.round) return p.u; const Dot d = unit(q - p.c); return p.left ? Dot{-d.y, d.x} : Dot{d.y, -d.x}; }
    static Dot nearest(const Piece& p, Dot q) { return p.round ? p.c + unit(q - p.c) * p.r : p.a + p.u * dot(q - p.a, p.u); }
    // Where two pieces cross, as near as possible to q
    static bool crossing(const Piece& s, const Piece& t, Dot q, Dot& out) {
        if (!s.round && !t.round) {
            const double k = cross(s.u, t.u);
            if (std::abs(k) < 0.05) return false;
            out = s.a + s.u * (cross(t.a - s.a, t.u) / k);
            return true;
        }
        Dot foot, along;
        double half;
        if (s.round && t.round) {
            const Dot d = t.c - s.c;
            const double l = size(d);
            if (l < 1e-6) return false;
            const double x = (l * l + s.r * s.r - t.r * t.r) / (2 * l);
            half = s.r * s.r - x * x;
            foot = s.c + d * (x / l);
            along = {-d.y / l, d.x / l};
        } else {
            const Piece &l = s.round ? t : s, &c = s.round ? s : t;
            foot = l.a + l.u * dot(c.c - l.a, l.u);
            half = c.r * c.r - dot(foot - c.c, foot - c.c);
            along = l.u;
        }
        if (half < 0) return false;
        const Dot a = foot + along * std::sqrt(half), b = foot - along * std::sqrt(half);
        out = size(a - q) < size(b - q) ? a : b;
        return true;
    }
    void join(const std::vector<int>& at_, FreePath& out, double main) const {
        const size_t n = at_.size();
        std::vector<Piece> p(n);
        for (size_t i = 0; i < n; ++i) {
            p[i] = between(at_, i);
            if (p[i].cost >= kNever) { const Dot a = at(at_[i]), b = at(at_[(i + 1) % n]); p[i] = Piece(); p[i].a = a; p[i].u = unit(b - a); } // too short for a fit
            if (!p[i].round) for (const double want : {0., main}) {
                if (want < 0) continue;
                const double l = size(at(at_[(i + 1) % n]) - at(at_[i])), by = std::remainder(std::atan2(p[i].u.y, p[i].u.x) - want, kPi / 2);
                const double most = want == main ? 0.7 : 0.35; // of the outline, how far its ends may move
                if (std::abs(by) * l / 2 < most * m_smooth && std::abs(by) < (want == main ? 0.3 : 0.05)) { const Dot u = p[i].u; p[i].u = {u.x * std::cos(by) + u.y * std::sin(by), u.y * std::cos(by) - u.x * std::sin(by)}; }
            }
        }
        std::vector<Dot> ends(n); // of piece i - 1, and where piece i begins
        std::vector<char> smooth(n, 0);
        for (size_t i = 0; i < n; ++i) {
            const Piece &s = p[(i + n - 1) % n], &t = p[i];
            const Dot q = at(at_[i]);
            smooth[i] = turnOf(tangent(s, q), tangent(t, q)) < (s.round || t.round ? 25 : 8);
            Dot x;
            if (!smooth[i] && crossing(s, t, q, x) && size(x - q) < 2 * m_smooth + 2) { ends[i] = x; continue; }
            ends[i] = !t.round ? nearest(t, q) : !s.round ? nearest(s, q) : (nearest(s, q) + nearest(t, q)) * 0.5;
        }
        for (size_t i = 0; i < n; ++i) {
            const Dot a = ends[i], b = ends[(i + 1) % n];
            if (size(b - a) < 1e-6) continue;
            if (p[i].round) {
                // through both ends and the middle of the arc that fits; where it goes on smoothly from a line, along that line
                const Piece &before = p[(i + n - 1) % n], &after = p[(i + 1) % n];
                const bool lead = smooth[i] && !before.round, tail = smooth[(i + 1) % n] && !after.round;
                FreePiece one = p[i].left ? through(a, middle(p[i], a, b), b) : through(a, middle(p[i], a, b), b);
                if (lead || tail) {
                    const FreePiece bent = lead ? along(a, before.u, b) : reversed(along(b, after.u * -1, a));
                    if (bent.kind == CurveKind::Arc && bent.left == one.left && size(middleOf(bent) - middleOf(one)) < 0.5 * m_smooth) one = bent;
                }
                out.pieces.push_back(shifted(one));
            } else out.pieces.push_back(shifted({CurveKind::Line, a, b, {}, 0, false}));
        }
        if (out.pieces.size() < 2) out.pieces.clear();
    }
    FreePiece shifted(FreePiece q) const { q.a = q.a + m_middle; q.b = q.b + m_middle; q.c = q.c + m_middle; return q; }
    static Dot middle(const Piece& p, Dot a, Dot b) { // of the arc from a to b
        const Dot u = a - p.c, v = b - p.c;
        double turn = std::atan2(cross(u, v), dot(u, v)) * (p.left ? 1 : -1);
        if (turn <= 0) turn += 2 * kPi;
        const double half = turn / 2 * (p.left ? 1 : -1);
        return p.c + Dot{u.x * std::cos(half) - u.y * std::sin(half), u.x * std::sin(half) + u.y * std::cos(half)} * (p.r / std::max(size(u), 1e-9));
    }
    static Dot middleOf(const FreePiece& q) { Piece p; p.c = q.c; p.r = q.r; p.left = q.left; return q.kind == CurveKind::Arc ? middle(p, q.a, q.b) : (q.a + q.b) * 0.5; }
    static FreePiece through(Dot a, Dot m, Dot b) {
        const Dot u = m - a, v = b - a;
        const double k = 2 * cross(u, v);
        if (std::abs(k) < 1e-9 * (1 + dot(v, v))) return {CurveKind::Line, a, b, {}, 0, false};
        const double uu = dot(u, u), vv = dot(v, v);
        const Dot c{(v.y * uu - u.y * vv) / k, (u.x * vv - v.x * uu) / k};
        return {CurveKind::Arc, a, b, a + c, size(c), cross(u, b - m) > 0};
    }
    static FreePiece along(Dot a, Dot t, Dot b) { // from a in the direction t to b
        const Dot n{-t.y, t.x}, v = b - a;
        const double side = dot(n, v);
        if (std::abs(side) < 1e-9) return {CurveKind::Line, a, b, {}, 0, false};
        const double s = dot(v, v) / (2 * side);
        return {CurveKind::Arc, a, b, a + n * s, std::abs(s), s > 0};
    }
    static FreePiece reversed(FreePiece q) { std::swap(q.a, q.b); q.left = !q.left; return q; }

    int m_n;
    double m_off, m_smooth;
    bool m_square = false;
    Piece m_circle;         // the whole outline is one, or it has
    std::vector<int> m_at;  // places where its pieces end
    Dot m_middle{0, 0};
    std::vector<Dot> m_p;
    std::vector<std::array<double, kSums>> m_sum;
};
// The direction, from 0 to 90 degrees, that lines of the picture share, and how much of all outlines has it
std::pair<double, double> mainWay(const std::vector<Shaper>& shapes) {
    std::vector<std::pair<double, double>> all;
    double length = 0;
    for (const auto& s : shapes) s.lines(all, length);
    std::vector<double> count(90, 0);
    for (const auto& [way, l] : all) count[size_t(std::clamp(int(way * 180 / kPi), 0, 89))] += l;
    int best = 0;
    double most = -1;
    const auto near = [&](int i) { double v = 0; for (int k = -3; k <= 3; ++k) v += count[size_t((i + k + 90) % 90)]; return v; };
    for (int i = 0; i < 90; ++i) if (near(i) > most) { most = near(i); best = i; }
    if (!(length > 0) || most < 0.3 * length) return {-1, 0};
    double way = (best + 0.5) * kPi / 180;
    for (const double wide : {0.09, 0.05}) { // long lines know it best
        double sum = 0, weight = 0;
        for (const auto& [w, l] : all) if (const double by = std::remainder(w - way, kPi / 2); std::abs(by) < wide) { sum += by * l * l * l; weight += l * l * l; }
        if (weight > 0) way += sum / weight;
    }
    if (std::abs(std::remainder(way, kPi / 2)) < 0.005) way = 0; // level is more likely than nearly level
    return {way < 0 ? way + kPi / 2 : way, most / length};
}
std::string number(double v) {
    const long long n = std::llround(v * 1000); // the decimal point must not depend on the language
    char b[40];
    std::snprintf(b, sizeof b, "%s%lld.%03lld", n < 0 ? "-" : "", std::llabs(n) / 1000, std::llabs(n) % 1000);
    return b;
}
} // namespace

bool transparent(const std::uint8_t* rgba, int width, int height) {
    size_t clear = 0;
    const size_t all = size_t(width) * size_t(height);
    for (size_t i = 0; i < all; ++i) clear += rgba[i * 4 + 3] < 32;
    return clear * 50 > all;
}

Traced trace(const std::uint8_t* rgba, int width, int height, const TraceOptions& o) {
    Traced out;
    if (width < 2 || height < 2) return out;
    Field f = inkOf(rgba, width, height, o.shape);
    const auto inside = [](double v, int most) { return int(std::lround(std::clamp(v, 0., double(most)))); };
    const int x0 = inside(o.left, width) + 1, x1 = inside(o.right, width) + 1, y0 = inside(o.top, height) + 1, y1 = inside(o.bottom, height) + 1;
    out.level = o.level >= 0 ? std::clamp(o.level, 1., 254.) : bestLevel(f, x0, y0, x1, y1);
    for (const auto& s : o.strokes) draw(f, s);
    for (int y = 0; y < f.h; ++y) for (int x = 0; x < f.w; ++x) if (x < x0 || x >= x1 || y < y0 || y >= y1) f.at(x, y) = 0;
    const double smooth = std::clamp(o.smooth, 0.3, 20.);
    std::vector<Shaper> shapes;
    size_t about = 0;
    bool crowded = false;
    double way = -1;
    // Tightly at first. A staircase needs more room, but one with all its lines level and upright is really made of steps.
    const bool steps = stepped(f, float(out.level));
    const Field sharp = steps ? f : Field{0, 0, {}};
    for (const double loose : {0.2, 0.3}) {
        if (loose > 0.2) f = sharp;
        blur(f, std::clamp(smooth * loose, 0.3, 2.)); // more would make every corner round
        const auto rings = ringsOf(f, float(out.level));
        std::vector<std::pair<double, size_t>> order; // the largest first
        for (size_t i = 0; i < rings.size(); ++i) if (const double a = std::abs(areaOf(rings[i])); a >= std::max(o.speck, 2.)) order.push_back({-a, i});
        std::sort(order.begin(), order.end());
        shapes.clear();
        about = 0;
        size_t points = 0;
        crowded = false;
        for (const auto& [a, i] : order) {
            if (about > kMostCurves) break; // these are already too many
            if (points + rings[i].size() > kMostPoints) { crowded = true; continue; }
            points += rings[i].size();
            const double own = std::clamp(roomOf(f, rings[i], float(out.level), 5 * smooth) / 5, std::min(0.5, smooth), smooth);
            shapes.emplace_back(rings[i], own, std::max(0.15, own * loose));
            shapes.back().find(false);
            about += shapes.back().count();
        }
        double share = 0;
        std::tie(way, share) = mainWay(shapes);
        if (share > 0.6) for (auto& one : shapes) one.find(true);
        if (crowded || !steps || (way == 0 && share > 0.6)) break;
    }
    out.full = crowded || about > kMostCurves;
    for (const Shaper& s : shapes) {
        FreePath path = s.path(way);
        if (path.pieces.empty()) continue;
        if (out.curves + path.pieces.size() > kMostCurves) { out.full = true; break; }
        out.curves += path.pieces.size();
        out.outlines.push_back(std::move(path));
    }
    return out;
}

std::string Traced::svg() const {
    std::string s;
    const auto dot = [](Dot p) { return number(p.x) + " " + number(p.y); };
    for (const auto& path : outlines) {
        if (path.pieces[0].kind == CurveKind::Circle) { const auto& c = path.pieces[0]; s += "<circle cx=\"" + number(c.c.x) + "\" cy=\"" + number(c.c.y) + "\" r=\"" + number(c.r) + "\"/>\n"; continue; }
        s += "<path d=\"M" + dot(path.pieces[0].a);
        for (const auto& q : path.pieces) {
            if (q.kind == CurveKind::Line) { s += "L" + dot(q.b); continue; }
            const Dot u = q.a - q.c, v = q.b - q.c;
            double turn = std::atan2(cross(u, v), tabcad::dot(u, v)) * (q.left ? 1 : -1);
            if (turn <= 0) turn += 2 * kPi;
            s += "A" + number(q.r) + " " + number(q.r) + " 0 " + (turn > kPi ? "1 " : "0 ") + (q.left ? "1 " : "0 ") + dot(q.b);
        }
        s += "Z\"/>\n";
    }
    return s;
}
} // namespace tabcad
