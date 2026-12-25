package io.github.brooswitminecraft.layeredslopes.slanted;

/**
 * Per-geometric-vertex lighting for the cap fan. A vertex has exactly one normal
 * and one shade regardless of which triangles reference it; a shared corner or
 * edge has the same values in both neighbouring cells. No collision changes.
 */
record CapLighting(Vertex[] perimeter, Vertex center) {
    record Normal(float x, float y, float z) {
        static Normal normalized(double x, double y, double z) {
            double length = Math.sqrt(x*x + y*y + z*z);
            return new Normal((float)(x/length), (float)(y/length), (float)(z/length));
        }
        static Normal gradient(double nw, double ne, double sw, double se, boolean ceiling) {
            double dx = ((ne - nw) + (se - sw)) / 2;
            double dz = ((sw - nw) + (se - ne)) / 2;
            double sign = ceiling ? -1 : 1;
            return normalized(-dx * sign, sign, -dz * sign);
        }
        static Normal average(Normal... normals) {
            double x = 0, y = 0, z = 0;
            for (Normal n : normals) { x += n.x; y += n.y; z += n.z; }
            return normalized(x,y,z);
        }
    }
    record Vertex(Normal normal, int shade) {}
    @FunctionalInterface interface Shade { int of(Normal n); }

    static CapLighting fromCorners(Normal nw, Normal ne, Normal sw, Normal se, boolean ceiling, Shade shade) {
        Normal[] order = {sw, Normal.average(sw,se), se, Normal.average(se,ne),
                ne, Normal.average(ne,nw), nw, Normal.average(nw,sw)};
        Vertex[] perimeter = new Vertex[8];
        for (int i = 0; i < 8; i++) {
            Normal n = order[ceiling ? 7-i : i];
            perimeter[i] = new Vertex(n, shade.of(n));
        }
        Normal center = Normal.average(nw,ne,sw,se);
        return new CapLighting(perimeter, new Vertex(center,shade.of(center)));
    }

    /** A surface exactly one block away may live two cells away from a zero/full-height corner. */
    static boolean withinCornerRange(double distance) { return distance < 1.0; }

    /** Subtle Minecraft-style diffuse shading, with no triangle-local AO. */
    static int color(float flat, float directional, float unshaded) {
        float softened = flat + 0.65f * (directional - flat);
        return Math.round(255 * Math.max(0, Math.min(1, softened / Math.max(0.01f, unshaded))));
    }
}
