/*

MIT License

DELABELLA - Delaunay triangulation library
Copyright (C) 2018 GUMIX - Marcin Sokalski

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

*/

// Changed for TabCAD: only the entrance with doubles, no log, and Exact in place of long double. The processors of
// Android devices have no long double, there every sum of it is a call of a function, and that took most of the time.
#include "Delabella.h"
#include <BRepMesh_DataStructureOfDelaun.hxx>
#include <Standard_Failure.hxx>
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdlib>
#include <utility>
#include <vector>

namespace tabcad {
namespace {
// A number as the sum of two doubles, about 32 digits
struct Exact {
    double hi, lo;
    Exact() = default;
    Exact(double a) : hi(a), lo(0) {}
    Exact(double a, double b) : hi(a), lo(b) {}
    Exact operator-() const { return {-hi, -lo}; }
};
inline Exact fast(double a, double b) { const double s = a + b; return {s, b - (s - a)}; } // |a| >= |b|
inline Exact sum(double a, double b) { const double s = a + b, t = s - a; return {s, (a - (s - t)) + (b - t)}; }
inline Exact product(double a, double b) {
    const double p = a * b;
#if defined(__aarch64__) || defined(__FMA__)
    return {p, std::fma(a, b, -p)};
#else
    const double u = 134217729. * a, v = 134217729. * b, ah = u - (u - a), al = a - ah, bh = v - (v - b), bl = b - bh;
    return {p, ((ah * bh - p) + ah * bl + al * bh) + al * bl};
#endif
}
inline Exact operator+(const Exact& a, const Exact& b) { Exact s = sum(a.hi, b.hi); const Exact t = sum(a.lo, b.lo); s = fast(s.hi, s.lo + t.hi); return fast(s.hi, s.lo + t.lo); }
inline Exact operator-(const Exact& a, const Exact& b) { return a + -b; }
inline Exact operator*(const Exact& a, const Exact& b) { const Exact p = product(a.hi, b.hi); return fast(p.hi, p.lo + (a.hi * b.lo + a.lo * b.hi)); }
inline bool operator<(const Exact& a, const Exact& b) { return a.hi < b.hi || (a.hi == b.hi && a.lo < b.lo); }
inline bool operator>(const Exact& a, const Exact& b) { return b < a; }
inline bool operator<=(const Exact& a, const Exact& b) { return !(b < a); }
inline bool operator==(const Exact& a, const Exact& b) { return a.hi == b.hi && a.lo == b.lo; }

typedef double Signed14; // the names are of the library
typedef double Signed15;
typedef Exact Unsigned28, Signed29, Signed31, Signed45, Signed62;

struct DelaBella_Vertex
{
  int               i;    // index of original point
  double            x, y; // coordinates (input copy)
  DelaBella_Vertex* next; // next silhouette vertex
};

struct DelaBella_Triangle
{
  DelaBella_Vertex*   v[3]; // 3 vertices spanning this triangle
  DelaBella_Triangle* f[3]; // 3 adjacent faces, f[i] is at the edge opposite to vertex v[i]
  DelaBella_Triangle* next; // next triangle (of delaunay set or hull set)
};

static Unsigned28 s14sqr(const Signed14& s)
{
  return (Unsigned28)((Signed29)s * s);
}

struct Norm
{
  Signed45 x;
  Signed45 y;
  Signed31 z;
};

struct Vect
{
  Signed15 x, y;
  Signed29 z;

  Norm cross(const Vect& v) const // cross prod
  {
    Norm n;
    n.x = (Signed45)y * v.z - (Signed45)z * v.y;
    n.y = (Signed45)z * v.x - (Signed45)x * v.z;
    n.z = (Signed29)x * v.y - (Signed29)y * v.x;
    return n;
  }
};

struct CDelaBella
{
  struct Face;

  struct Vert : DelaBella_Vertex
  {
    Unsigned28 z;
    Face*      sew;

    Vect operator-(const Vert& v) const // diff
    {
      Vect d;
      d.x = (Signed15)x - (Signed15)v.x;
      d.y = (Signed15)y - (Signed15)v.y;
      d.z = (Signed29)z - (Signed29)v.z;
      return d;
    }

    static bool overlap(const Vert* v1, const Vert* v2) { return v1->x == v2->x && v1->y == v2->y; }

    bool operator<(const Vert& v) const { return u28cmp(this, &v) < 0; }

    static int u28cmp(const void* a, const void* b)
    {
      Vert* va = (Vert*)a;
      Vert* vb = (Vert*)b;
      if (va->z < vb->z)
        return -1;
      if (va->z > vb->z)
        return 1;
      if (va->y < vb->y)
        return -1;
      if (va->y > vb->y)
        return 1;
      if (va->x < vb->x)
        return -1;
      if (va->x > vb->x)
        return 1;
      if (va->i < vb->i)
        return -1;
      if (va->i > vb->i)
        return 1;
      return 0;
    }
  };

  struct Face : DelaBella_Triangle
  {
    Norm n;

    static Face* Alloc(Face** from)
    {
      Face* f = *from;
      *from   = (Face*)f->next;
      f->next = 0;
      return f;
    }

    void Free(Face** to)
    {
      next = *to;
      *to  = this;
    }

    Face* Next(const Vert* p) const
    {
      // return next face in same direction as face vertices are (cw/ccw)

      if (v[0] == p)
        return (Face*)f[1];
      if (v[1] == p)
        return (Face*)f[2];
      if (v[2] == p)
        return (Face*)f[0];
      return 0;
    }

    Signed62 dot(const Vert& p) const // dot
    {
      Vect d = p - *(Vert*)v[0];
      // The usual numbers are enough unless the point lies almost on the face
      const double a = n.x.hi * d.x, b = n.y.hi * d.y, c = n.z.hi * d.z.hi, sum = a + b + c;
      if (std::fabs(sum) > 1e-14 * (std::fabs(a) + std::fabs(b) + std::fabs(c)))
        return sum;
      return (Signed62)n.x * d.x + (Signed62)n.y * d.y + (Signed62)n.z * d.z;
    }

    Norm cross() const // cross of diffs
    {
      return (*(Vert*)v[1] - *(Vert*)v[0]).cross(*(Vert*)v[2] - *(Vert*)v[0]);
    }
  };

  Vert* vert_alloc = nullptr;
  Face* face_alloc = nullptr;
  int max_verts = 0;
  int max_faces = 0;

  Face* first_dela_face = nullptr;
  Face* first_hull_face = nullptr;
  Vert* first_hull_vert = nullptr;

  int inp_verts = 0;
  int out_verts = 0;

  CDelaBella() = default;
  CDelaBella(const CDelaBella&) = delete;
  ~CDelaBella()
  {
    free(face_alloc);
    free(vert_alloc);
  }

  int Triangulate()
  {
    int points = inp_verts;
    std::sort(vert_alloc, vert_alloc + points);

    // remove dups
    {
      int w = 0, r = 1; // skip initial no-dups block
      while (r < points && !Vert::overlap(vert_alloc + r, vert_alloc + w))
      {
        w++;
        r++;
      }

      w++;

      while (r < points)
      {
        r++;

        // skip dups
        while (r < points && Vert::overlap(vert_alloc + r, vert_alloc + r - 1))
          r++;

        // copy next no-dups block
        while (r < points && !Vert::overlap(vert_alloc + r, vert_alloc + r - 1))
          vert_alloc[w++] = vert_alloc[r++];
      }

      if (points - w)
      {
        points = w;
      }
    }

    if (points < 3)
    {
      if (points == 2)
      {
        first_hull_vert    = vert_alloc + 0;
        vert_alloc[0].next = (DelaBella_Vertex*)vert_alloc + 1;
        vert_alloc[1].next = 0;
      }
      else
      {
        first_hull_vert    = vert_alloc + 0;
        vert_alloc[0].next = 0;
      }

      return -points;
    }

    int hull_faces = 2 * points - 4;

    if (max_faces < hull_faces)
    {
      if (max_faces)
        free(face_alloc);
      max_faces  = 0;
      face_alloc = (Face*)malloc(sizeof(Face) * hull_faces);
      if (face_alloc)
        max_faces = hull_faces;
      else
      {
        return 0;
      }
    }

    for (int i = 1; i < hull_faces; i++)
      face_alloc[i - 1].next = face_alloc + i;
    face_alloc[hull_faces - 1].next = 0;

    Face* cache = face_alloc;
    Face* hull  = 0;

    Face f; // tmp
    f.v[0] = vert_alloc + 0;
    f.v[1] = vert_alloc + 1;
    f.v[2] = vert_alloc + 2;
    f.n    = f.cross();

    bool colinear = f.n.z == 0;
    int  i        = 3;

    /////////////////////////////////////////////////////////////////////////
    // UNTIL INPUT IS COPLANAR, GROW IT IN FORM OF A 2D CONTOUR
    /*
    . |                |         after adding     . |        ________* L
    . \ Last points to / Head     next point      . \ ______/        /
    .  *____          |             ----->        .H *____          |
    .  |\_  \_____    |                           .  |\_  \_____    |
    .   \ \_      \__* - Tail points to Last      .   \ \_      \__* T
    .    \  \_      /                             .    \  \_      /
    .     \__ \_ __/                              .     \__ \_ __/
    .        \__* - Head points to Tail           .        \__/
    */

    Vert* head = (Vert*)f.v[0];
    Vert* tail = (Vert*)f.v[1];
    Vert* last = (Vert*)f.v[2];

    head->next = tail;
    tail->next = last;
    last->next = head;

    while (i < points && f.dot(vert_alloc[i]) == 0)
    {
      Vert* v = vert_alloc + i;

      // it is enough to test just 1 non-zero coord
      // but we want also to test stability (assert)
      // so we calc all signs...

      // why not testing sign of dot prod of 2 normals?
      // that way we'd fall into precision problems

      Norm LvH = (*v - *last).cross(*head - *last);
      bool lvh = (f.n.x > 0 && LvH.x > 0) || (f.n.x < 0 && LvH.x < 0) || (f.n.y > 0 && LvH.y > 0)
                 || (f.n.y < 0 && LvH.y < 0) || (f.n.z > 0 && LvH.z > 0)
                 || (f.n.z < 0 && LvH.z < 0);

      Norm TvL = (*v - *tail).cross(*last - *tail);
      bool tvl = (f.n.x > 0 && TvL.x > 0) || (f.n.x < 0 && TvL.x < 0) || (f.n.y > 0 && TvL.y > 0)
                 || (f.n.y < 0 && TvL.y < 0) || (f.n.z > 0 && TvL.z > 0)
                 || (f.n.z < 0 && TvL.z < 0);

      if (lvh && !tvl) // insert new f on top of e(2,0) = (last,head)
      {
        // f.v[0] = head;
        f.v[1] = last;
        f.v[2] = v;

        last->next = v;
        v->next    = head;
        tail       = last;
      }
      else if (tvl && !lvh) // insert new f on top of e(1,2) = (tail,last)
      {
        f.v[0] = last;
        // f.v[1] = tail;
        f.v[2] = v;

        tail->next = v;
        v->next    = last;
        head       = last;
      }
      else
      {
        // wtf? dilithium crystals are fucked.
        assert(0);
      }

      last = v;
      i++;
    }

    if (i == points)
    {
      if (colinear)
      {
        first_hull_vert = head;
        last->next      = 0; // break contour, make it a list
        return -points;
      }
      else
      {
        if (points > 3)
        {
        }
        else
        {

          first_dela_face       = Face::Alloc(&cache);
          first_dela_face->next = 0;
          first_hull_face       = Face::Alloc(&cache);
          first_hull_face->next = 0;

          first_dela_face->f[0] = first_dela_face->f[1] = first_dela_face->f[2] = first_hull_face;
          first_hull_face->f[0] = first_hull_face->f[1] = first_hull_face->f[2] = first_dela_face;

          head->sew = tail->sew = last->sew = first_hull_face;

          if (f.n.z < 0)
          {
            first_dela_face->v[0] = head;
            first_dela_face->v[1] = tail;
            first_dela_face->v[2] = last;
            first_hull_face->v[0] = last;
            first_hull_face->v[1] = tail;
            first_hull_face->v[2] = head;

            // reverse silhouette
            head->next = last;
            last->next = tail;
            tail->next = head;

            first_hull_vert = last;
          }
          else
          {
            first_dela_face->v[0] = last;
            first_dela_face->v[1] = tail;
            first_dela_face->v[2] = head;
            first_hull_face->v[0] = head;
            first_hull_face->v[1] = tail;
            first_hull_face->v[2] = last;

            first_hull_vert = head;
          }

          first_dela_face->n = first_dela_face->cross();
          first_hull_face->n = first_hull_face->cross();

          return 3;
        }

        // retract last point it will be added as a cone's top later
        last = head;
        head = (Vert*)head->next;
        i--;
      }
    }

    /////////////////////////////////////////////////////////////////////////
    // CREATE CONE HULL WITH TOP AT cloud[i] AND BASE MADE OF CONTOUR LIST
    // in 2 ways :( - depending on at which side of the contour a top vertex appears

    Vert* q = vert_alloc + i;

    if (f.dot(*q) > 0)
    {
      Vert* p = last;
      Vert* n = (Vert*)p->next;

      Face* first_side = Face::Alloc(&cache);
      first_side->v[0] = p;
      first_side->v[1] = n;
      first_side->v[2] = q;
      first_side->n    = first_side->cross();
      hull             = first_side;

      p = n;
      n = (Vert*)n->next;

      Face* prev_side  = first_side;
      Face* prev_base  = 0;
      Face* first_base = 0;

      do
      {
        Face* base = Face::Alloc(&cache);
        base->v[0] = n;
        base->v[1] = p;
        base->v[2] = last;
        base->n    = base->cross();

        Face* side = Face::Alloc(&cache);
        side->v[0] = p;
        side->v[1] = n;
        side->v[2] = q;
        side->n    = side->cross();

        side->f[2] = base;
        base->f[2] = side;

        side->f[1]      = prev_side;
        prev_side->f[0] = side;

        base->f[0] = prev_base;
        if (prev_base)
          prev_base->f[1] = base;
        else
          first_base = base;

        prev_base = base;
        prev_side = side;

        p = n;
        n = (Vert*)n->next;
      } while (n != last);

      Face* last_side = Face::Alloc(&cache);
      last_side->v[0] = p;
      last_side->v[1] = n;
      last_side->v[2] = q;
      last_side->n    = last_side->cross();

      last_side->f[1] = prev_side;
      prev_side->f[0] = last_side;

      last_side->f[0]  = first_side;
      first_side->f[1] = last_side;

      first_base->f[0] = first_side;
      first_side->f[2] = first_base;

      last_side->f[2] = prev_base;
      prev_base->f[1] = last_side;

      i++;
    }
    else
    {
      Vert* p = last;
      Vert* n = (Vert*)p->next;

      Face* first_side = Face::Alloc(&cache);
      first_side->v[0] = n;
      first_side->v[1] = p;
      first_side->v[2] = q;
      first_side->n    = first_side->cross();
      hull             = first_side;

      p = n;
      n = (Vert*)n->next;

      Face* prev_side  = first_side;
      Face* prev_base  = 0;
      Face* first_base = 0;

      do
      {
        Face* base = Face::Alloc(&cache);
        base->v[0] = p;
        base->v[1] = n;
        base->v[2] = last;
        base->n    = base->cross();

        Face* side = Face::Alloc(&cache);
        side->v[0] = n;
        side->v[1] = p;
        side->v[2] = q;
        side->n    = side->cross();

        side->f[2] = base;
        base->f[2] = side;

        side->f[0]      = prev_side;
        prev_side->f[1] = side;

        base->f[1] = prev_base;
        if (prev_base)
          prev_base->f[0] = base;
        else
          first_base = base;

        prev_base = base;
        prev_side = side;

        p = n;
        n = (Vert*)n->next;
      } while (n != last);

      Face* last_side = Face::Alloc(&cache);
      last_side->v[0] = n;
      last_side->v[1] = p;
      last_side->v[2] = q;
      last_side->n    = last_side->cross();

      last_side->f[0] = prev_side;
      prev_side->f[1] = last_side;

      last_side->f[1]  = first_side;
      first_side->f[0] = last_side;

      first_base->f[1] = first_side;
      first_side->f[2] = first_base;

      last_side->f[2] = prev_base;
      prev_base->f[0] = last_side;

      i++;
    }

    /////////////////////////////////////////////////////////////////////////
    // ACTUAL ALGORITHM

    for (; i < points; i++)
    {
      // ValidateHull(alloc, 2 * i - 4);

      Vert* _q = vert_alloc + i;
      Vert* _p = vert_alloc + i - 1;
      Face* _f = hull;

      // 1. FIND FIRST VISIBLE FACE
      //    simply iterate around last vertex using last added triangle adjecency info
      while (_f->dot(*_q) <= 0)
      {
        _f = _f->Next(_p);
        if (_f == hull)
        {
          // if no visible face can be located at last vertex,
          // let's run through all faces (approximately last to first),
          // yes this is emergency fallback and should not ever happen.
          _f = face_alloc + 2 * i - 4 - 1;
          while (_f->dot(*_q) <= 0)
          {
            if (_f == face_alloc) // no face is visible? you must be kidding!
              return 0;
            _f--;
          }
        }
      }

      // 2. DELETE VISIBLE FACES & ADD NEW ONES
      //    (we also build silhouette (vertex loop) between visible & invisible faces)

      // push first visible face onto stack (of visible faces)
      Face* stack = _f;
      _f->next    = _f; // old trick to use list pointers as 'on-stack' markers
      while (stack)
      {
        // pop, take care of last item ptr (it's not null!)
        _f    = stack;
        stack = (Face*)_f->next;
        if (stack == _f)
          stack = 0;
        _f->next = 0;

        // copy parts of old face that we still need after removal
        Vert* fv[3] = {(Vert*)_f->v[0], (Vert*)_f->v[1], (Vert*)_f->v[2]};
        Face* ff[3] = {(Face*)_f->f[0], (Face*)_f->f[1], (Face*)_f->f[2]};

        // delete visible face
        _f->Free(&cache);

        // check all 3 neighbors
        for (int e = 0; e < 3; e++)
        {
          Face* n = ff[e];
          if (n && !n->next) // ensure neighbor is not processed yet & isn't on stack
          {
            if (n->dot(*_q) <= 0) // if neighbor is not visible we have slihouette edge
            {
              // build face

              // ab: given face adjacency [index][],
              // it provides [][2] vertex indices on shared edge (CCW order)
              const static int ab[3][2] = {{1, 2}, {2, 0}, {0, 1}};

              Vert* a = fv[ab[e][0]];
              Vert* b = fv[ab[e][1]];

              Face* s = Face::Alloc(&cache);
              s->v[0] = a;
              s->v[1] = b;
              s->v[2] = _q;

              s->n    = s->cross();
              s->f[2] = n;

              // change neighbour's adjacency from old visible face to cone side
              if (n->f[0] == _f)
                n->f[0] = s;
              else if (n->f[1] == _f)
                n->f[1] = s;
              else if (n->f[2] == _f)
                n->f[2] = s;
              else
                assert(0);

              // build silhouette needed for sewing sides in the second pass
              a->sew  = s;
              a->next = b;
            }
            else
            {
              // disjoin visible faces
              // so they won't be processed more than once

              if (n->f[0] == _f)
                n->f[0] = 0;
              else if (n->f[1] == _f)
                n->f[1] = 0;
              else if (n->f[2] == _f)
                n->f[2] = 0;
              else
                assert(0);

              // push neighbor face, it's visible and requires processing
              n->next = stack ? stack : n;
              stack   = n;
            }
          }
        }
      }

      // 3. SEW SIDES OF CONE BUILT ON SLIHOUTTE SEGMENTS

      hull = face_alloc + 2 * i - 4 + 1; // last added face

      // last face must contain part of the silhouette
      // (edge between its v[0] and v[1])
      Vert* entry = (Vert*)hull->v[0];

      Vert* pr = entry;
      do
      {
        // sew pr<->nx
        Vert* nx      = (Vert*)pr->next;
        pr->sew->f[0] = nx->sew;
        nx->sew->f[1] = pr->sew;
        pr            = nx;
      } while (pr != entry);
    }

    assert(2 * i - 4 == hull_faces);
    // ValidateHull(alloc, hull_faces);

    // needed?
    for (i = 0; i < points; i++)
    {
      vert_alloc[i].next = 0;
      vert_alloc[i].sew  = 0;
    }

    i                = 0;
    Face** prev_dela = &first_dela_face;
    Face** prev_hull = &first_hull_face;
    for (int j = 0; j < hull_faces; j++)
    {
      Face* _f = face_alloc + j;
      if (_f->n.z < 0)
      {
        *prev_dela = _f;
        prev_dela  = (Face**)&_f->next;
        i++;
      }
      else
      {
        *prev_hull = _f;
        prev_hull  = (Face**)&_f->next;
        if (((Face*)_f->f[0])->n.z < 0)
        {
          _f->v[1]->next         = _f->v[2];
          ((Vert*)_f->v[1])->sew = _f;
        }
        if (((Face*)_f->f[1])->n.z < 0)
        {
          _f->v[2]->next         = _f->v[0];
          ((Vert*)_f->v[2])->sew = _f;
        }
        if (((Face*)_f->f[2])->n.z < 0)
        {
          _f->v[0]->next         = _f->v[1];
          ((Vert*)_f->v[0])->sew = _f;
        }
      }
    }

    *prev_dela = 0;
    *prev_hull = 0;

    first_hull_vert = (Vert*)first_hull_face->v[0];

    // todo link slihouette verts into contour
    // and sew its edges with hull faces

    return 3 * i;
  }

  bool ReallocVerts(int points)
  {
    inp_verts = points;
    out_verts = 0;

    first_dela_face = 0;
    first_hull_face = 0;
    first_hull_vert = 0;

    if (max_verts < points)
    {
      if (max_verts)
      {
        free(vert_alloc);
        vert_alloc = 0;
        max_verts  = 0;
      }

      vert_alloc = (Vert*)malloc(sizeof(Vert) * points);
      if (vert_alloc)
        max_verts = points;
      else
      {
        return false;
      }
    }

    return true;
  }

  int Triangulate(const std::vector<double>& xy)
  {
    const int points = int(xy.size() / 2);
    if (!ReallocVerts(points))
      return 0;
    for (int i = 0; i < points; i++)
    {
      Vert* v = vert_alloc + i;
      v->i    = i;
      v->x    = xy[2 * i];
      v->y    = xy[2 * i + 1];
      v->z    = s14sqr(v->x) + s14sqr(v->y);
    }
    return out_verts = Triangulate();
  }
};
} // namespace

void Delabella::buildBaseTriangulation() {
    const Handle(BRepMesh_DataStructureOfDelaun)& mesh = getStructure();
    const int count = mesh->NbNodes();
    std::vector<double> at; at.reserve(2 * (count + 4));
    double low[2] = {1e300, 1e300}, high[2] = {-1e300, -1e300};
    const auto add = [&](double x, double y) { at.push_back(x); at.push_back(y); };
    for (int i = 1; i <= count; ++i) {
        const gp_XY& p = mesh->GetNode(i).Coord(); add(p.X(), p.Y());
        for (int k = 0; k < 2; ++k) { low[k] = std::min(low[k], p.Coord(k + 1)); high[k] = std::max(high[k], p.Coord(k + 1)); }
    }
    // Four corners around everything
    const double more = 0.1 * std::hypot(high[0] - low[0], high[1] - low[1]);
    for (int k = 0; k < 2; ++k) { low[k] -= more; high[k] += more; }
    for (const auto& [x, y] : {std::pair(low[0], low[1]), std::pair(high[0], low[1]), std::pair(high[0], high[1]), std::pair(low[0], high[1])}) { add(x, y); mesh->AddNode(BRepMesh_Vertex(x, y, BRepMesh_Free)); }
    for (size_t i = 0; i < at.size(); ++i) at[i] = (at[i] - low[i % 2]) / (high[i % 2] - low[i % 2]) - 0.5;
    CDelaBella all;
    if (all.Triangulate(at) <= 0) throw Standard_Failure("no triangles");
    for (const DelaBella_Triangle* t = all.first_dela_face; t; t = t->next) {
        const int node[3] = {t->v[0]->i + 1, t->v[2]->i + 1, t->v[1]->i + 1};
        int edge[3]; Standard_Boolean along[3];
        for (int k = 0; k < 3; ++k) { const int e = mesh->AddLink(BRepMesh_Edge(node[k], node[(k + 1) % 3], BRepMesh_Free)); edge[k] = std::abs(e); along[k] = e > 0; }
        mesh->AddElement(BRepMesh_Triangle(edge, along, BRepMesh_Free));
    }
}
}
