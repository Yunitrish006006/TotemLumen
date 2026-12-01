package dev.totem.lumen.scene;

/**
 * Immutable camera/frame data captured during Minecraft's extraction phase.
 *
 * <p>The renderer can safely retain this record without retaining a Minecraft Camera, Level, Vec3,
 * or Quaternion object.</p>
 */
public record FrameSnapshot(
        long frameIndex,
        String dimensionId,
        double cameraX,
        double cameraY,
        double cameraZ,
        float rotationX,
        float rotationY,
        float rotationZ,
        float rotationW,
        float fovDegrees,
        boolean detachedCamera
) {
    // 擷取時把相機姿態存成數值。後續錄製這一幀的指令時，相機即使已經移動，仍可使用同一個視角。
    public FrameSnapshot {
        frameIndex = EnvironmentFrameState.packFrameIndex(frameIndex, dimensionId);
    }
}
