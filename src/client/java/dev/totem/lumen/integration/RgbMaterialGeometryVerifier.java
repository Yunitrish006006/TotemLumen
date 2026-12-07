package dev.totem.lumen.integration;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.BitSet;

/** CPU-only checks for the actual surfaces shared by both RGB material detail modes. */
public final class RgbMaterialGeometryVerifier {
    private RgbMaterialGeometryVerifier() {}

    public static void verify() {
        var pixels = new BitSet();
        pixels.set(0);
        pixels.set(2);
        var striped = new RgbDoorMasks.Frame(4, 1, pixels);
        var panel = new RgbMaterialGeometry.Builder();
        panel.quad(rotatedFace(.25), striped);
        var flat = panel.finish();
        for (int i = 0; i < 4; i++) {
            double y = (i + .5)/4;
            require(flat.blocks(-.5,y,.9,1,y,.4) == (i % 2 == 0), "oblique ray and rotated texture");
        }
        require(flat.outline() != null && flat.outline().stream().anyMatch(
                e -> e.y0() == .75 && e.y1() == .75 && Math.abs(e.z0()-e.z1()) > 0),
                "projected cutout edges follow rotated UVs");
        require(!flat.blocks(0,.1,.4,.25,.1,.4), "contact at receiver endpoint");
        require(!flat.blocks(.5,.1,.4,1,.1,.4), "geometry behind source");
        require(flat.slabMask(Direction.WEST) == null, "flat custom model must retain its actual depth");

        var nativeSlab = new RgbMaterialGeometry.Builder();
        nativeSlab.quad(rotatedFace(0), striped);
        nativeSlab.quad(rotatedFace(3./16), striped);
        var nativeGeometry = nativeSlab.finish();
        require(nativeGeometry.slabMask(Direction.WEST) != null, "native slab retains texel column extrusion");
        require(nativeGeometry.slabMask(Direction.EAST) == null, "state must select the actual slab location");
        var custom = new RgbMaterialGeometry.Builder();
        custom.quad(rotatedFace(0), striped);
        custom.quad(rotatedFace(3./16), striped);
        custom.quad(rotatedFace(.1), striped);
        require(custom.finish().slabMask(Direction.WEST) == null, "custom interior face requires 3D traversal");

        var shaft = Shapes.box(.375,.375,0,.625,.625,1);
        var head = Shapes.box(0,0,.75,1,1,1);
        var piston = RgbMaterialGeometry.boxes(Shapes.or(shaft, head));
        require(piston.blocks(-1,.5,.2,2,.5,.2), "piston shaft casts");
        require(!piston.blocks(-1,.8,.2,2,.8,.2), "gap around piston shaft transmits");
        require(piston.blocks(-1,.8,.9,2,.8,.9), "piston plate casts through the full width");
        require(piston.equals(RgbMaterialGeometry.boxes(Shapes.or(shaft,head))), "repeat pose geometry equality");
        require(piston.outline() != null && !piston.outline().isEmpty(), "piston projects its 3D edges");
        var flatAgain = new RgbMaterialGeometry.Builder();
        flatAgain.quad(rotatedFace(.25), striped);
        require(flat.equals(flatAgain.finish()), "repeat textured pose geometry equality");
    }

    private static RgbMaterialGeometry.Vertex[] rotatedFace(double x) {
        return new RgbMaterialGeometry.Vertex[]{
                new RgbMaterialGeometry.Vertex(new Vec3(x,0,0), 0,0),
                new RgbMaterialGeometry.Vertex(new Vec3(x,0,1), 0,1),
                new RgbMaterialGeometry.Vertex(new Vec3(x,1,1), 1,1),
                new RgbMaterialGeometry.Vertex(new Vec3(x,1,0), 1,0)
        };
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("RGB material geometry: " + message);
    }
}
