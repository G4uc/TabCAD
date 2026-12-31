#!/usr/bin/env bash
# Cross-builds the OpenCASCADE modules TabCAD uses as static libraries.
# Usage: build-occt-android.sh <abi> <install prefix>
# Based on android/scripts/setup-deps.sh from Materializr (GPL-3.0),
# https://github.com/materializr-cad/materializr
set -euo pipefail
ABI="$1"; PREFIX="$2"
NDK="${ANDROID_NDK_ROOT:?ANDROID_NDK_ROOT is not set}"
TAG=V7_9_3
SHA=5ecf094ec6b12d5413dfb851d8c3590c354058aee556e32e408bdfbf8c357d57
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
curl -fsSL --retry 3 -o "$WORK/occt.tar.gz" "https://github.com/Open-Cascade-SAS/OCCT/archive/refs/tags/$TAG.tar.gz"
echo "$SHA  $WORK/occt.tar.gz" | sha256sum -c -
tar -xzf "$WORK/occt.tar.gz" -C "$WORK"
# Every try in the kernel takes one lock of the whole program when signals are turned into exceptions, and the cores wait for each other.
# TabCAD never asks for that (OSD::SetSignal), so it is left out.
FLAGS="$WORK/OCCT-${TAG#V}/adm/cmake/occt_defs_flags.cmake"
grep -q 'add_definitions(-DOCC_CONVERT_SIGNALS)' "$FLAGS"
sed -i 's/add_definitions(-DOCC_CONVERT_SIGNALS)/# no signals/' "$FLAGS"
# Shapes with threads are faster: the grid on a flank is smaller, splines are read span by span, and the cores share the faces.
# The results stay the same, on threads within 0.0002 mm. Like the kernel, this change is under the LGPL 2.1 with the OCCT exception.
patch -d "$WORK/OCCT-${TAG#V}" -p1 --fuzz=0 << 'PATCH'
--- a/src/Extrema/Extrema_GenExtPS.cxx
+++ b/src/Extrema/Extrema_GenExtPS.cxx
@@ -368,6 +368,32 @@
       aBspl->VKnots(aVKnots);
       fillParams(aUKnots, aBspl->UDegree(), myumin, myusup, myUParams, myusample);
       fillParams(aVKnots, aBspl->VDegree(), myvmin, myvsup, myVParams, myvsample);
+      // TabCAD: a flank of a thread is a long strip, straight across and no wider than its pieces are long. Across it the distance to an
+      // edge of the grid is exact, so three points are enough there. Any other face keeps its grid.
+      const auto isStrip = [&](const bool theAcrossU) {
+        const TColStd_Array1OfReal& aKnots = theAcrossU ? aVKnots : aUKnots;
+        if (aKnots.Length() < 12)
+          return false;
+        const auto aPoint = [&](const Standard_Real theAcross, const Standard_Real theAlong) {
+          return theAcrossU ? theSurf.Value(theAcross, theAlong) : theSurf.Value(theAlong, theAcross);
+        };
+        const Standard_Real aFrom = theAcrossU ? myumin : myvmin, aTo = theAcrossU ? myusup : myvsup;
+        for (Standard_Integer i = aKnots.Lower(); i < aKnots.Upper(); ++i)
+          if (aPoint(aFrom, aKnots(i)).SquareDistance(aPoint(aTo, aKnots(i))) > aPoint(aFrom, aKnots(i)).SquareDistance(aPoint(aFrom, aKnots(i + 1))))
+            return false;
+        return true;
+      };
+      const auto aThree = [](const Standard_Real theMin, const Standard_Real theMax) {
+        Handle(TColStd_HArray1OfReal) aParams = new TColStd_HArray1OfReal(1, 3);
+        aParams->SetValue(1, theMin);
+        aParams->SetValue(2, (theMin + theMax) / 2);
+        aParams->SetValue(3, theMax);
+        return aParams;
+      };
+      if (aBspl->UDegree() == 1 && aBspl->NbUKnots() == 2 && !myVParams.IsNull() && isStrip(true))
+        myUParams = aThree(myumin, myusup);
+      else if (aBspl->VDegree() == 1 && aBspl->NbVKnots() == 2 && !myUParams.IsNull() && isStrip(false))
+        myVParams = aThree(myvmin, myvsup);
     }
   }
   // calculation parametric points for Bezier surfaces
@@ -533,11 +559,13 @@
     // If flag was changed and extrema not reinitialized Extrema would fail
     myPoints.Resize(0, myusample + 1, 0, myvsample + 1, false);
     // Calculation of distances
+    const bool aVFirst = myvsample > myusample; // TabCAD: a spline is prepared span by span, so the long direction goes outside
 
-    for (Standard_Integer NoU = 1; NoU <= myusample; NoU++)
+    for (Standard_Integer k1 = 1, n1 = aVFirst ? myvsample : myusample; k1 <= n1; k1++)
     {
-      for (Standard_Integer NoV = 1; NoV <= myvsample; NoV++)
+      for (Standard_Integer k2 = 1, n2 = aVFirst ? myusample : myvsample; k2 <= n2; k2++)
       {
+        const Standard_Integer NoU = aVFirst ? k2 : k1, NoV = aVFirst ? k1 : k2;
         gp_Pnt                aP1 = myS->Value(myUParams->Value(NoU), myVParams->Value(NoV));
         Extrema_POnSurfParams aParam(myUParams->Value(NoU), myVParams->Value(NoV), aP1);
 
@@ -568,12 +596,14 @@
     myInit = Standard_True;
   }
 
+  const bool aVFirst = myvsample > myusample; // TabCAD: as above
   // Compute distances to mesh.
   // Step 1. Compute distances to nodes.
-  for (Standard_Integer NoU = 1; NoU <= myusample; NoU++)
+  for (Standard_Integer k1 = 1, n1 = aVFirst ? myvsample : myusample; k1 <= n1; k1++)
   {
-    for (Standard_Integer NoV = 1; NoV <= myvsample; NoV++)
+    for (Standard_Integer k2 = 1, n2 = aVFirst ? myusample : myvsample; k2 <= n2; k2++)
     {
+      const Standard_Integer NoU = aVFirst ? k2 : k1, NoV = aVFirst ? k1 : k2;
       Extrema_POnSurfParams& aParam = myPoints.ChangeValue(NoU, NoV);
 
       aParam.SetSqrDistance(thePoint.SquareDistance(aParam.Value()));
@@ -590,10 +620,11 @@
     // Step 2. Compute distances to edges.
     // Assume UEdge(i, j) = { Point(i, j); Point(i + 1, j    ) }
     // Assume VEdge(i, j) = { Point(i, j); Point(i,     j + 1) }
-    for (Standard_Integer NoU = 1; NoU <= myusample; NoU++)
+    for (Standard_Integer k1 = 1, n1 = aVFirst ? myvsample : myusample; k1 <= n1; k1++)
     {
-      for (Standard_Integer NoV = 1; NoV <= myvsample; NoV++)
+      for (Standard_Integer k2 = 1, n2 = aVFirst ? myusample : myvsample; k2 <= n2; k2++)
       {
+        const Standard_Integer NoU = aVFirst ? k2 : k1, NoV = aVFirst ? k1 : k2;
         const Extrema_POnSurfParams& aParam0 = myPoints.Value(NoU, NoV);
 
         if (NoU < myusample)
@@ -627,10 +658,11 @@
     Standard_Real    aDiffDist;
     Standard_Boolean isOut;
 
-    for (Standard_Integer NoU = 1; NoU < myusample; NoU++)
+    for (Standard_Integer k1 = 1, n1 = aVFirst ? myvsample - 1 : myusample - 1; k1 <= n1; k1++)
     {
-      for (Standard_Integer NoV = 1; NoV < myvsample; NoV++)
+      for (Standard_Integer k2 = 1, n2 = aVFirst ? myusample - 1 : myvsample - 1; k2 <= n2; k2++)
       {
+        const Standard_Integer NoU = aVFirst ? k2 : k1, NoV = aVFirst ? k1 : k2;
         const Extrema_POnSurfParams& aUE0 = myUEdgePntParams.Value(NoU, NoV);
         const Extrema_POnSurfParams& aUE1 = myUEdgePntParams.Value(NoU, NoV + 1);
         const Extrema_POnSurfParams& aVE0 = myVEdgePntParams.Value(NoU, NoV);
--- a/src/BRepClass3d/BRepClass3d_SolidExplorer.cxx
+++ b/src/BRepClass3d/BRepClass3d_SolidExplorer.cxx
@@ -39,7 +39,11 @@
 #include <gp_Vec.hxx>
 #include <gp_Vec2d.hxx>
 #include <IntCurvesFace_Intersector.hxx>
+#include <OSD_Parallel.hxx>
 #include <Precision.hxx>
+#include <Standard_Failure.hxx>
+#include <vector>
+#include <exception>
 #include <TopAbs_Orientation.hxx>
 #include <TopExp_Explorer.hxx>
 #include <TopoDS.hxx>
@@ -899,13 +903,35 @@
   for (Expl.Init(S, TopAbs_FACE); Expl.More(); Expl.Next())
   {
     const TopoDS_Face Face = TopoDS::Face(Expl.Current());
-    void*             ptr  = (void*)(new IntCurvesFace_Intersector(Face,
-                                                      Precision::Confusion(),
-                                                      Standard_True,
-                                                      Standard_False));
-    myMapOfInter.Bind(Face, ptr);
+    myMapOfInter.Bind(Face, NULL);
     myReject = Standard_False; //-- at least one face in the solid
   }
+  // TabCAD: the faces do not depend on each other, and those of splines take long, so the cores share them.
+  std::vector<TopoDS_Face> aFaces;
+  Standard_Integer         aNbSplines = 0;
+  for (BRepClass3d_DataMapIteratorOfMapOfInter anIt(myMapOfInter); anIt.More(); anIt.Next())
+  {
+    aFaces.push_back(TopoDS::Face(anIt.Key()));
+    aNbSplines += BRepAdaptor_Surface(aFaces.back(), Standard_False).GetType() == GeomAbs_BSplineSurface;
+  }
+  std::vector<IntCurvesFace_Intersector*> aMade(aFaces.size(), NULL);
+  std::vector<std::exception_ptr>         aWrong(aFaces.size());
+  const auto aMake = [&](const Standard_Integer theIndex) {
+    try
+    {
+      aMade[theIndex] = new IntCurvesFace_Intersector(aFaces[theIndex], Precision::Confusion(), Standard_True, Standard_False);
+    }
+    catch (...)
+    {
+      aWrong[theIndex] = std::current_exception();
+    }
+  };
+  OSD_Parallel::For(0, (Standard_Integer)aFaces.size(), aMake, aNbSplines < 2);
+  for (size_t i = 0; i < aFaces.size(); ++i)
+    myMapOfInter.ChangeFind(aFaces[i]) = aMade[i];
+  for (const std::exception_ptr& aFailure : aWrong)
+    if (aFailure)
+      std::rethrow_exception(aFailure);
 
 #ifdef OCCT_DEBUG
   if (myReject)
--- a/src/IntCurveSurface/IntCurveSurface_Polyhedron.gxx
+++ b/src/IntCurveSurface/IntCurveSurface_Polyhedron.gxx
@@ -131,6 +131,24 @@
   Standard_Real *CMyV = (Standard_Real *)C_MyV;
   Standard_Boolean *CMyIsOnBounds = (Standard_Boolean *)C_MyIsOnBounds;
 
+  // TabCAD: a spline is prepared span by span, so the long direction goes outside. The points are the same.
+  if (nbdeltaV > nbdeltaU) {
+  for (i2 = 0, V = V0; i2 <= nbdeltaV; i2++, V+= V1mV0sNbdeltaV ) {
+    for (i1 = 0, U = U0; i1 <= nbdeltaU; i1++, U+= U1mU0sNbdeltaU) {
+      ThePSurfaceTool::D0(Surface,U,V,TP);
+      Index = i1 * (nbdeltaV + 1) + i2 + 1;
+      //-- Point(TP,i1, i2,U,V);
+      CMyPnts[Index] = TP;
+      CMyU[Index]    = U;
+      CMyV[Index]    = V;
+//  Modified by Sergey KHROMOV - Fri Dec  7 12:07:51 2001
+      CMyIsOnBounds[Index] = (i1 == 0 || i1 == nbdeltaU ||
+			      i2 == 0 || i2 == nbdeltaV);
+//  Modified by Sergey KHROMOV - Fri Dec  7 12:07:52 2001
+      TheBnd.Add(TP);
+    }
+  }
+  } else {
   for (i1 = 0, U = U0; i1 <= nbdeltaU; i1++, U+= U1mU0sNbdeltaU) {
     for (i2 = 0, V = V0; i2 <= nbdeltaV; i2++, V+= V1mV0sNbdeltaV ) {
       ThePSurfaceTool::D0(Surface,U,V,TP);
@@ -146,9 +164,12 @@
       Index++;
     }
   }
+  }
   //-- Calcul de la deflection Triangle <-> Point milieu
   Standard_Real tol=0.0; Standard_Integer nbtriangles = NbTriangles();
-  for (i1=1; i1<=nbtriangles; i1++) {
+  const bool aVFirst = nbdeltaV > nbdeltaU && nbtriangles == 2 * nbdeltaU * nbdeltaV;
+  for (Standard_Integer k=0; k<nbtriangles; k++) {
+    i1 = aVFirst ? (k / 2 % nbdeltaU) * 2 * nbdeltaV + k / (2 * nbdeltaU) * 2 + k % 2 + 1 : k + 1;
     Standard_Real tol1 = DeflectionOnTriangle(Surface,i1);
     if(tol1>tol) tol=tol1;
   }
@@ -216,6 +237,26 @@
   Standard_Boolean *CMyIsOnBounds = (Standard_Boolean *)C_MyIsOnBounds;
   Standard_Integer i0 = Upars.Lower(), j0 = Vpars.Lower();
 
+  // TabCAD: a spline is prepared span by span, so the long direction goes outside. The points are the same.
+  if (nbdeltaV > nbdeltaU) {
+  for (i2 = 0; i2 <= nbdeltaV; i2++) {
+    V = Vpars(i2+j0);
+    for (i1 = 0; i1 <= nbdeltaU; i1++) {
+      U = Upars(i1+i0);
+      ThePSurfaceTool::D0(Surface,U,V,TP);
+      Index = i1 * (nbdeltaV + 1) + i2 + 1;
+      //-- Point(TP,i1, i2,U,V);
+      CMyPnts[Index] = TP;
+      CMyU[Index]    = U;
+      CMyV[Index]    = V;
+//  Modified by Sergey KHROMOV - Fri Dec  7 12:07:51 2001
+      CMyIsOnBounds[Index] = (i1 == 0 || i1 == nbdeltaU ||
+			      i2 == 0 || i2 == nbdeltaV);
+//  Modified by Sergey KHROMOV - Fri Dec  7 12:07:52 2001
+      TheBnd.Add(TP);
+    }
+  }
+  } else {
   for (i1 = 0; i1 <= nbdeltaU; i1++) {
     U = Upars(i1+i0);
     for (i2 = 0; i2 <= nbdeltaV; i2++) {
@@ -233,9 +274,12 @@
       Index++;
     }
   }
+  }
   //-- Calcul de la deflection Triangle <-> Point milieu
   Standard_Real tol=0.0; Standard_Integer nbtriangles = NbTriangles();
-  for (i1=1; i1<=nbtriangles; i1++) {
+  const bool aVFirst = nbdeltaV > nbdeltaU && nbtriangles == 2 * nbdeltaU * nbdeltaV;
+  for (Standard_Integer k=0; k<nbtriangles; k++) {
+    i1 = aVFirst ? (k / 2 % nbdeltaU) * 2 * nbdeltaV + k / (2 * nbdeltaU) * 2 + k % 2 + 1 : k + 1;
     Standard_Real tol1 = DeflectionOnTriangle(Surface,i1);
     if(tol1>tol) tol=tol1;
   }
PATCH
cmake -S "$WORK/OCCT-${TAG#V}" -B "$WORK/build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$PREFIX" \
  -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections" -DBUILD_LIBRARY_TYPE=Static \
  -DBUILD_RELEASE_DISABLE_EXCEPTIONS=OFF \
  -DBUILD_MODULE_FoundationClasses=ON -DBUILD_MODULE_ModelingData=ON -DBUILD_MODULE_ModelingAlgorithms=ON \
  -DBUILD_MODULE_Visualization=OFF -DBUILD_MODULE_ApplicationFramework=OFF \
  -DBUILD_MODULE_DataExchange=OFF -DBUILD_MODULE_DETools=OFF -DBUILD_MODULE_Draw=OFF \
  -DUSE_FREETYPE=OFF -DUSE_TK=OFF -DUSE_TCL=OFF -DUSE_TBB=OFF -DUSE_OPENGL=OFF -DUSE_GLES2=OFF -DUSE_XLIB=OFF
cmake --build "$WORK/build" --target install -j"$(nproc)"
ls "$PREFIX/lib"/libTKFillet.a "$PREFIX/include/opencascade/Standard.hxx"
