package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.totem.lumen.TotemLumenClient;

import java.util.ArrayList;
import java.util.List;

/**
 * GPU copy of the combined server/predicted and held-light field.
 * Call on the render thread. A failed or oversized snapshot cannot be rendered by this atlas.
 */
public final class RgbGpuLightAtlas {
    public static final int MAX_SECTIONS = 1024;
    public static final int HASH_SIZE = 2048;
    private static final int COLUMNS = 64;
    private static final int TILE_WIDTH = 8;
    private static final int TILE_HEIGHT = 256;
    private static final int ATLAS_WIDTH = COLUMNS * TILE_WIDTH;
    // Limit expensive snapshot merging and full texture uploads to four attempts per second.
    private static final long UPDATE_INTERVAL_NANOS = 250_000_000L;
    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("RgbFieldAtlas", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("RgbFieldIndex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final List<Retired> retired = new ArrayList<>();
    private static Resources current;
    private static long generation = Long.MIN_VALUE;
    private static String activeDimension;
    private static long uploads;
    private static long lastAttemptNanos = Long.MIN_VALUE;
    private static boolean ready;
    private static long rejectedGeneration = Long.MIN_VALUE;
    private static String rejectedDimension;

    private RgbGpuLightAtlas() {}

    public static BindGroupLayout layout() {
        return LAYOUT;
    }

    public static boolean ready() {
        return ready && current != null;
    }

    public static void bind(RenderPass pass) {
        if (!ready()) throw new IllegalStateException("RGB light atlas is not ready");
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        pass.setUniform("RgbFieldAtlas", current.atlasView, sampler);
        pass.setUniform("RgbFieldIndex", current.indexView, sampler);
    }

    /** Rebuilds a complete, immutable generation before making it available for drawing. */
    public static boolean prepare(String dimension) {
        reapRetired();
        long start = System.nanoTime();
        // Keep the last complete atlas visible while edits and held-light updates coalesce.
        // A different dimension or device must always be prepared immediately.
        if (lastAttemptNanos != Long.MIN_VALUE && start - lastAttemptNanos < UPDATE_INTERVAL_NANOS) {
            if (ready && current != null && dimension.equals(activeDimension)
                    && current.device == RenderSystem.getDevice()) return true;
            if (!ready && dimension.equals(rejectedDimension)) return false;
        }
        lastAttemptNanos = start;
        var snapshot = ClientGameplayLightField.gpuSnapshot(dimension);
        if (ready && dimension.equals(activeDimension) && snapshot.generation() == generation
                && current != null && current.device == RenderSystem.getDevice()) return true;
        if (!ready && dimension.equals(rejectedDimension) && snapshot.generation() == rejectedGeneration) return false;
        if (snapshot.sections().size() > MAX_SECTIONS) {
            rejectedDimension = dimension;
            rejectedGeneration = snapshot.generation();
            ready = false;
            TotemLumenClient.LOGGER.warn("RGB GPU light atlas capacity exceeded: sections={}, limit={}",
                    snapshot.sections().size(), MAX_SECTIONS);
            return false;
        }

        // Each row accommodates 64 sections. The shader uses this same tile layout.
        int atlasHeight = Math.max(1, (snapshot.sections().size() + COLUMNS - 1) / COLUMNS) * TILE_HEIGHT;
        Resources replacement = null;
        try (var pixels = new NativeImage(ATLAS_WIDTH, atlasHeight, true);
             var index = new NativeImage(HASH_SIZE, 4, true)) {
            // Index row 3 holds slot+1, so zero remains the empty-bucket marker.
            boolean[] occupied = new boolean[HASH_SIZE];
            int slot = 0;
            for (var section : snapshot.sections()) {
                int bucket = hash(section.x(), section.y(), section.z()) & (HASH_SIZE - 1);
                while (occupied[bucket]) bucket = (bucket + 1) & (HASH_SIZE - 1);
                occupied[bucket] = true;
                index.setPixelABGR(bucket, 0, section.x());
                index.setPixelABGR(bucket, 1, section.y());
                index.setPixelABGR(bucket, 2, section.z());
                index.setPixelABGR(bucket, 3, slot + 1);
                char[] values = section.values();
                int x0 = (slot % COLUMNS) * TILE_WIDTH;
                int y0 = (slot / COLUMNS) * TILE_HEIGHT;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x += 2) {
                            int cell = (y << 8) | (z << 4) | x;
                            int pair = values[cell] | (values[cell + 1] << 16);
                            pixels.setPixelABGR(x0 + x / 2, y0 + y * 16 + z, pair);
                        }
                    }
                }
                slot++;
            }

            GpuDevice gpu = RenderSystem.getDevice();
            replacement = Resources.create(gpu, atlasHeight);
            var encoder = gpu.createCommandEncoder();
            encoder.writeToTexture(replacement.atlas, pixels, 0, 0, 0, 0);
            encoder.writeToTexture(replacement.index, index, 0, 0, 0, 0);
            encoder.submit();
            retireCurrent();
            current = replacement;
            replacement = null;
            activeDimension = dimension;
            generation = snapshot.generation();
            ready = true;
            rejectedDimension = null;
            rejectedGeneration = Long.MIN_VALUE;
            uploads++;
            TotemLumenClient.LOGGER.info("RGB GPU atlas uploaded: sections={}, bytes={}, generation={}, uploads={}, ms={}",
                    slot, (long) ATLAS_WIDTH * atlasHeight * 4 + HASH_SIZE * 4L * 4,
                    generation, uploads, (System.nanoTime() - start) / 1_000_000.0);
            return true;
        } catch (RuntimeException | Error failure) {
            ready = false;
            rejectedDimension = dimension;
            rejectedGeneration = snapshot.generation();
            if (replacement != null) replacement.close();
            TotemLumenClient.LOGGER.error("RGB GPU atlas upload failed", failure);
            return false;
        }
    }

    /** Stops publishing the current atlas and waits for queued GPU work before destroying it. */
    public static void close() {
        ready = false;
        if (current != null) retireCurrent();
        activeDimension = null;
        generation = Long.MIN_VALUE;
        rejectedDimension = null;
        rejectedGeneration = Long.MIN_VALUE;
        lastAttemptNanos = Long.MIN_VALUE;
        reapRetired();
    }

    /** Waits for every retired atlas before Minecraft tears down its device. */
    public static void shutdown() {
        close();
        for (Retired entry : retired) {
            if (!entry.fence.awaitCompletion(GpuFence.NO_TIMEOUT)) {
                throw new IllegalStateException("RGB light atlas fence did not complete during shutdown");
            }
            entry.fence.close();
            entry.resources.close();
        }
        retired.clear();
    }

    /** Drain again from the render lifecycle while resources are awaiting GPU completion. */
    public static void reapRetired() {
        retired.removeIf(entry -> {
            if (!entry.fence.awaitCompletion(0)) return false;
            entry.fence.close();
            entry.resources.close();
            return true;
        });
    }

    private static void retireCurrent() {
        if (current == null) return;
        var encoder = current.device.createCommandEncoder();
        GpuFence fence = encoder.createFence();
        encoder.submit();
        retired.add(new Retired(current, fence));
        current = null;
    }

    // Must match rgb_light_field.glsl; Java integer overflow matches GLSL uint wrapping.
    private static int hash(int x, int y, int z) {
        return x * 0x8da6b343 ^ y * 0xd8163841 ^ z * 0xcb1ab31f;
    }

    private record Retired(Resources resources, GpuFence fence) {}

    private static final class Resources implements AutoCloseable {
        private GpuDevice device;
        private GpuTexture atlas;
        private GpuTexture index;
        private GpuTextureView atlasView;
        private GpuTextureView indexView;

        private static Resources create(GpuDevice gpu, int atlasHeight) {
            Resources result = new Resources();
            result.device = gpu;
            try {
                int flags = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST;
                result.atlas = gpu.createTexture("RGB light field", flags, GpuFormat.RGBA8_UNORM,
                        ATLAS_WIDTH, atlasHeight, 1, 1);
                result.atlasView = gpu.createTextureView(result.atlas);
                result.index = gpu.createTexture("RGB light section index", flags, GpuFormat.RGBA8_UNORM,
                        HASH_SIZE, 4, 1, 1);
                result.indexView = gpu.createTextureView(result.index);
                return result;
            } catch (RuntimeException | Error failure) {
                result.close();
                throw failure;
            }
        }

        @Override
        public void close() {
            if (atlasView != null) atlasView.close();
            if (indexView != null) indexView.close();
            if (atlas != null) atlas.close();
            if (index != null) index.close();
        }
    }
}
