package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.integration.RgbDoorMasks;
import net.minecraft.core.Direction;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** Geometry regression for an aperture below 1/16 block and an oblique ray through a thick panel. */
final class RgbDoorProjectionVerifier {
    private RgbDoorProjectionVerifier() {}

    static void verify() {
        var source = new Vector3d(.45, .55, 0);
        var edges = rectangle(.482, .506, .508, .529);
        double area = 0, litArea = 0;
        for (boolean upper : new boolean[]{false, true}) {
            var triangle = receiver(upper);
            if (!triangle.project(source, new Vector3d(0,0,1), Direction.Axis.Z, 0, edges))
                throw new AssertionError("Small rectangular cutout exceeded projection budget");
            for (var cell : triangle.cells) {
                double u = 0, v = 0, twiceArea = 0;
                var corners = cell.vertices();
                for (int i = 0; i < corners.size(); i++) {
                    var a = corners.get(i);
                    var b = corners.get((i + 1) % corners.size());
                    twiceArea += a.u()*b.v() - b.u()*a.v();
                    u += a.u();
                    v += a.v();
                }
                u /= corners.size();
                v /= corners.size();
                boolean visible = insideBothFaces(source, u, v);
                for (var corner : corners) {
                    if (insideBothFaces(source, .999 * corner.u() + .001 * u, .999 * corner.v() + .001 * v) != visible)
                        throw new AssertionError("Projected polygon spans both illuminated and opaque material");
                }
                if (twiceArea < -1e-12) throw new AssertionError("Projected fragment winding reversed");
                area += .5 * twiceArea;
                if (visible) litArea += .5 * twiceArea;
            }
        }
        // The projection of a clear rectangular prism is the intersection of its front and back apertures.
        double width = (source.x + (.508-source.x)*2/1.1875) - (source.x + (.482-source.x)*2);
        double height = (source.y + (.529-source.y)*2) - (source.y + (.506-source.y)*2/1.1875);
        if (Math.abs(area-1) > 1e-7 || Math.abs(litArea-width*height) > 1e-7)
            throw new AssertionError("Lost small window or double counted receiving geometry: " + litArea);

        var diagonal = receiver(false);
        diagonal.cut(source, 2, new Vector3d(.225, .275, 1), new Vector3d(.725, .775, 1));
        if (!diagonal.hasContour || diagonal.cells.size() != 1)
            throw new AssertionError("A projected contour exactly on the native diagonal must retain both triangles");

        var dense = new ArrayList<RgbDoorMasks.Edge>();
        for (int i = 1; i < 64; i++) {
            dense.add(new RgbDoorMasks.Edge(i/64., 0, i/64., 1));
            dense.add(new RgbDoorMasks.Edge(0, i/64., 1, i/64.));
        }
        if (receiver(false).project(source, new Vector3d(0,0,1), Direction.Axis.Z, 0, dense))
            throw new AssertionError("Dense projection exceeded the fragment budget without falling back");
    }

    private static RgbDoorProjection.Triangle receiver(boolean upper) {
        var a = new Vector3d(0,0,2);
        var c = new Vector3d(1,1,2);
        return upper ? new RgbDoorProjection.Triangle(a,c,new Vector3d(0,1,2),true)
                : new RgbDoorProjection.Triangle(a,new Vector3d(1,0,2),c,false);
    }

    private static List<RgbDoorMasks.Edge> rectangle(double u0, double v0, double u1, double v1) {
        return List.of(new RgbDoorMasks.Edge(u0,v0,u1,v0), new RgbDoorMasks.Edge(u1,v0,u1,v1),
                new RgbDoorMasks.Edge(u0,v1,u1,v1), new RgbDoorMasks.Edge(u0,v0,u0,v1));
    }

    private static boolean insideBothFaces(Vector3d source, double u, double v) {
        for (double t : new double[]{.5, 1.1875 / 2}) {
            double x = source.x + (u-source.x)*t;
            double y = source.y + (v-source.y)*t;
            if (x < .482 || x > .508 || y < .506 || y > .529) return false;
        }
        return true;
    }
}
