package io.github.brooswitminecraft.layeredslopes.slanted;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import io.github.brooswitminecraft.layeredslopes.slanted.CapLighting.Normal;

class CapLightingTest {
    private static final Normal UP = new Normal(0,1,0);
    private static int tone(Normal n) {
        float diffuse = .6f*n.x()*n.x() + (.75f+.25f*n.y())*n.y()*n.y() + .8f*n.z()*n.z();
        return CapLighting.color(1, diffuse, 1);
    }
    @Test void flatCapsMatchVanilla() {
        assertEquals(1, Normal.gradient(1,1,1,1,false).y());
        Normal down = Normal.gradient(1,1,1,1,true);
        assertEquals(-1, down.y());
        assertEquals(255, CapLighting.color(1,1,1));
        assertEquals(128, CapLighting.color(.5f,.5f,1));
        assertEquals(255, CapLighting.color(.9f,.9f,.9f));
    }
    @Test void planarGradientMatchesSurfaceAndMirrorsCeiling() {
        Normal n = Normal.gradient(0,.5,-.25,.25,false);
        assertEquals(-.5f, n.x()/n.y(), 1e-6);
        assertEquals(.25f, n.z()/n.y(), 1e-6);
        assertEquals(1, n.x()*n.x()+n.y()*n.y()+n.z()*n.z(), 1e-6);
        Normal down = Normal.gradient(0,.5,-.25,.25,true);
        assertEquals(-n.x(),down.x(),1e-6);
        assertEquals(-n.y(),down.y(),1e-6);
        assertEquals(-n.z(),down.z(),1e-6);
    }
    @Test void sharedEdgeHasIdenticalMidpointAndEndpointLightingAcrossCells() {
        Normal a = Normal.gradient(0,.25,.5,1,false);
        Normal b = Normal.gradient(0,.75,0,.75,false);
        CapLighting left = CapLighting.fromCorners(UP,a,UP,b,false,CapLightingTest::tone);
        CapLighting right = CapLighting.fromCorners(a,UP,b,UP,false,CapLightingTest::tone);
        // Left east edge [SE,Emid,NE] and right west [SW,Wmid,NW].
        assertEquals(left.perimeter()[2],right.perimeter()[0]);
        assertEquals(left.perimeter()[3],right.perimeter()[7]);
        assertEquals(left.perimeter()[4],right.perimeter()[6]);
        // The center is one common vertex, not one value per triangle.
        assertEquals(left.center(),CapLighting.fromCorners(UP,a,UP,b,false,CapLightingTest::tone).center());
    }
    @Test void ceilingReversesWindingWithoutChangingSharedVertexAttributes() {
        Normal n = Normal.gradient(0,.5,0,.5,true);
        CapLighting a = CapLighting.fromCorners(n,n,n,n,false,CapLightingTest::tone);
        CapLighting b = CapLighting.fromCorners(n,n,n,n,true,CapLightingTest::tone);
        for (int i=0;i<8;i++) assertEquals(a.perimeter()[i],b.perimeter()[7-i]);
    }
    @Test void distantVerticalCellsCannotAffectCornerLighting() {
        // A zero-height floor at Y=16 can read Y=14, whose highest full-block surface
        // is Y=15. A full-height ceiling at Y=15 has the mirrored dependency on Y=17.
        // Vanilla only invalidates meshes one cell from a block edit.
        for (int origin : new int[] {-16, 0, 16}) {
            for (int layers = 1; layers <= 16; layers++) {
                double fraction = layers/16.0;
                assertFalse(CapLighting.withinCornerRange(Math.abs(origin - (origin-2+fraction))));
                assertFalse(CapLighting.withinCornerRange(Math.abs(origin+1 - (origin+2+1-fraction))));
            }
        }
        assertTrue(CapLighting.withinCornerRange(15.0/16));
        assertTrue(CapLighting.withinCornerRange(0.0));
        assertFalse(CapLighting.withinCornerRange(1.0));
    }
    @Test void slopeDarkeningIsSubtleAndContinuous() {
        assertTrue(CapLighting.color(1,.6f,1) > 180);
        assertTrue(CapLighting.color(1,.9f,1) > CapLighting.color(1,.6f,1));
        assertEquals(255,CapLighting.color(1,1,1));
    }
}
