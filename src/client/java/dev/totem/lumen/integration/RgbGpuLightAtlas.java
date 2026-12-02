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
import java.util.Map;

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
    // Coalesce light changes and snapshot merges to at most four attempts per second.
    private static final long UPDATE_INTERVAL_NANOS = 250_000_000L;
    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("RgbFieldAtlas", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("RgbFieldIndex", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final List<Retired> retired = new ArrayList<>();
    private static Resources current;
    private static Map<RgbGpuAtlasPlan.Key, RgbGpuAtlasPlan.Entry> slots = Map.of();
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

    /** Keeps stable atlas slots and uploads the changed sections before publishing a generation. */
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

        GpuDevice gpu = RenderSystem.getDevice();
        boolean reuse = ready && current != null && current.device == gpu && dimension.equals(activeDimension);
        Resources replacement = null;
        try {
            RgbGpuAtlasPlan plan = RgbGpuAtlasPlan.build(snapshot.sections(), reuse ? slots : Map.of());
            // A fixed allocation keeps slots stable as sections are added and removed. Only
            // referenced slots are sampled; the unused texels need not be initialized.
            Resources destination = reuse ? current : (replacement = Resources.create(gpu, MAX_SECTIONS / COLUMNS * TILE_HEIGHT));
            boolean writeIndex = !reuse || plan.indexChanged();
            long bytes = (long) plan.writes().size() * TILE_WIDTH * TILE_HEIGHT * 4;
            try (var tile = new NativeImage(TILE_WIDTH, TILE_HEIGHT, false);
                 var index = writeIndex ? new NativeImage(HASH_SIZE, 4, true) : null) {
                var encoder = gpu.createCommandEncoder();
                for (var entry : plan.writes()) {
                    char[] values = entry.values();
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x += 2) {
                                int cell = (y << 8) | (z << 4) | x;
                                tile.setPixelABGR(x / 2, y * 16 + z,
                                        values[cell] | (values[cell + 1] << 16));
                            }
                        }
                    }
                    int slot = entry.slot();
                    encoder.writeToTexture(destination.atlas, tile, 0, 0,
                            (slot % COLUMNS) * TILE_WIDTH, (slot / COLUMNS) * TILE_HEIGHT);
                }
                if (writeIndex) {
                    int[] words = RgbGpuAtlasPlan.indexWords(plan.entries());
                    for (int row = 0; row < 4; row++) {
                        for (int bucket = 0; bucket < HASH_SIZE; bucket++) {
                            index.setPixelABGR(bucket, row, words[row * HASH_SIZE + bucket]);
                        }
                    }
                    encoder.writeToTexture(destination.index, index, 0, 0, 0, 0);
                    bytes += HASH_SIZE * 4L * 4;
                }
                encoder.submit();
            }
            if (!reuse) {
                retireCurrent();
                current = replacement;
                replacement = null;
            }
            slots = plan.entries();
            activeDimension = dimension;
            generation = snapshot.generation();
            ready = true;
            rejectedDimension = null;
            rejectedGeneration = Long.MIN_VALUE;
            uploads++;
            TotemLumenClient.LOGGER.info("RGB GPU atlas uploaded: sections={}, changed={}, index={}, bytes={}, residentBytes={}, generation={}, uploads={}, ms={}",
                    slots.size(), plan.writes().size(), writeIndex, bytes,
                    (long) ATLAS_WIDTH * (MAX_SECTIONS / COLUMNS * TILE_HEIGHT) * 4 + HASH_SIZE * 4L * 4,
                    generation, uploads, (System.nanoTime() - start) / 1_000_000.0);
            return true;
        } catch (RuntimeException | Error failure) {
            ready = false;
            rejectedDimension = dimension;
            rejectedGeneration = snapshot.generation();
            // A copy may have been submitted before the failure. Never reuse a possibly
            // partially updated generation; retire it behind the GPU completion fence.
            if (replacement != null) retire(replacement);
            if (current != null) retireCurrent();
            slots = Map.of();
            activeDimension = null;
            generation = Long.MIN_VALUE;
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
        slots = Map.of();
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
        retire(current);
        current = null;
    }

    private static void retire(Resources resources) {
        var encoder = resources.device.createCommandEncoder();
        GpuFence fence = encoder.createFence();
        encoder.submit();
        retired.add(new Retired(resources, fence));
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
