package dev.totem.lumen.vulkan;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gpu.GpuDynamicEntityScene;
import dev.totem.lumen.gpu.GpuFluidScene;
import dev.totem.lumen.gpu.GpuPbrTextureScene;
import dev.totem.lumen.gpu.GpuPbrSurfaceSetScene;
import dev.totem.lumen.integration.LabPbrTextureRegistry;
import dev.totem.lumen.geometry.BlockSurfaceSetRegistry;
import dev.totem.lumen.material.PbrTextureData;

import java.nio.ByteBuffer;
import java.util.List;

/** Packs/copies the P18 resource-pack texture tail independently from geometry scene data. */
public final class P18PbrTextureGpuUploader {
    private static volatile long lastBaseByteOffset = -1L;
    private static volatile long lastCopyBytes;
    private static long lastPackedTextureRevision = Long.MIN_VALUE;
    private static long lastPackedSurfaceRevision = Long.MIN_VALUE;
    private static boolean copyPending;
    private static int lastLoggedTextureCount = -1;
    private static int lastLoggedTexelCount = -1;
    private static int lastLoggedDroppedTextures = -1;
    private static int lastLoggedAlphaTextures = -1;
    private static int lastLoggedAnimatedTextures = -1;
    private static int lastLoggedTimelineWords = -1;

    private P18PbrTextureGpuUploader() {
    }

    /** Force-pack current decoded texture state during a full scene rebuild. */
    public static synchronized void pack(ByteBuffer buffer) {
        packSnapshot(
                buffer,
                LabPbrTextureRegistry.revision(),
                BlockSurfaceSetRegistry.revision(),
                LabPbrTextureRegistry.snapshot(),
                BlockSurfaceSetRegistry.snapshot()
        );
    }

    /** Pack only when resource-pack decode/reload changed the P18 texture payload. */
    public static synchronized boolean packIfDirty(ByteBuffer buffer) {
        long textureRevision = LabPbrTextureRegistry.revision();
        long surfaceRevision = BlockSurfaceSetRegistry.revision();
        // 表面對應表和紋理內容會分別更新，任一版本變動都要重打包，避免面上的 handle 指到舊貼圖。
        if (textureRevision == lastPackedTextureRevision
                && surfaceRevision == lastPackedSurfaceRevision) {
            return false;
        }
        packSnapshot(
                buffer,
                textureRevision,
                surfaceRevision,
                LabPbrTextureRegistry.snapshot(),
                BlockSurfaceSetRegistry.snapshot()
        );
        return true;
    }

    private static void packSnapshot(
            ByteBuffer buffer,
            long textureRevision,
            long surfaceRevision,
            List<PbrTextureData> textures,
            BlockSurfaceSetRegistry.Snapshot surfaceSets
    ) {
        int pixelBaseWord = buffer.getInt(3 * Integer.BYTES);
        int capacityWidth = buffer.getInt(51 * Integer.BYTES);
        int capacityHeight = buffer.getInt(52 * Integer.BYTES);
        int pixelCount = Math.multiplyExact(capacityWidth, capacityHeight);

        int p14BaseWord = Math.addExact(pixelBaseWord, pixelCount);
        int p17BaseWord = Math.addExact(
                p14BaseWord,
                P14ModelMeshGpuLayout.MAX_STORAGE_WORDS
        );
        int p14eBaseWord = Math.addExact(
                p17BaseWord,
                GpuDynamicEntityScene.MAX_STORAGE_WORDS
        );
        int p18BaseWord = Math.addExact(
                p14eBaseWord,
                GpuFluidScene.MAX_STORAGE_WORDS
        );

        GpuPbrSurfaceSetScene.PackResult surfaces =
                GpuPbrSurfaceSetScene.pack(buffer, p18BaseWord, surfaceSets);
        int textureBaseWord = Math.addExact(
                p18BaseWord,
                GpuPbrSurfaceSetScene.MAX_STORAGE_WORDS
        );
        GpuPbrTextureScene.PackResult packed =
                GpuPbrTextureScene.pack(buffer, textureBaseWord, textures);

        lastBaseByteOffset = (long) p18BaseWord * Integer.BYTES;
        lastCopyBytes = (long) (
                GpuPbrSurfaceSetScene.MAX_STORAGE_WORDS + packed.usedWords()
        ) * Integer.BYTES;
        lastPackedTextureRevision = textureRevision;
        lastPackedSurfaceRevision = surfaceRevision;
        copyPending = true;

        if (lastLoggedTextureCount != packed.textureCount()
                || lastLoggedTexelCount != packed.texelCount()
                || lastLoggedDroppedTextures != packed.droppedTextures()
                || lastLoggedAlphaTextures != packed.alphaTextures()
                || lastLoggedAnimatedTextures != packed.animatedTextures()
                || lastLoggedTimelineWords != packed.animationTimelineWords()) {
            lastLoggedTextureCount = packed.textureCount();
            lastLoggedTexelCount = packed.texelCount();
            lastLoggedDroppedTextures = packed.droppedTextures();
            lastLoggedAlphaTextures = packed.alphaTextures();
            lastLoggedAnimatedTextures = packed.animatedTextures();
            lastLoggedTimelineWords = packed.animationTimelineWords();

            TotemLumenClient.LOGGER.info(
                    "P18 PBR GPU scene: surfaceSets={}, texturedCubeFaces={}, textures={}, "
                            + "texels={}, alphaTextures={}, animatedTextures={}, timelineTicks={}, "
                            + "downsampled={}, dropped={}, bytes={}, maxBytes={}, format={}",
                    surfaces.surfaceSetCount(),
                    surfaces.texturedFaces(),
                    packed.textureCount(),
                    packed.texelCount(),
                    packed.alphaTextures(),
                    packed.animatedTextures(),
                    packed.animationTimelineWords(),
                    packed.downsampledTextures(),
                    packed.droppedTextures(),
                    lastCopyBytes,
                    GpuPbrSurfaceSetScene.MAX_STORAGE_BYTES
                            + GpuPbrTextureScene.MAX_STORAGE_BYTES,
                    LabPbrTextureRegistry.declaredFormat()
            );
            if (packed.droppedTextures() > 0) {
                TotemLumenClient.LOGGER.warn(
                        "P18 resident texture scene exceeded bounded texel/timeline capacity; "
                                + "{} texture(s) use baseline material fallback",
                        packed.droppedTextures()
                );
            }
            if (packed.interpolatedAnimations() > 0) {
                TotemLumenClient.LOGGER.info(
                        "P18 animated textures requested interpolation on {} texture(s); "
                                + "current baseline preserves frame timing but uses discrete frame sampling",
                        packed.interpolatedAnimations()
                );
            }
            if (packed.truncatedAnimations() > 0) {
                TotemLumenClient.LOGGER.warn(
                        "P18 animation timeline cap reached for {} texture(s); cycles are bounded to {} ticks",
                        packed.truncatedAnimations(),
                        GpuPbrTextureScene.MAX_TIMELINE_TICKS_PER_TEXTURE
                );
            }
        }
    }

    public static long lastBaseByteOffset() {
        return lastBaseByteOffset;
    }

    public static long lastCopyBytes() {
        return lastCopyBytes;
    }

    public static synchronized boolean consumeCopyPending() {
        boolean pending = copyPending;
        copyPending = false;
        return pending;
    }
}
