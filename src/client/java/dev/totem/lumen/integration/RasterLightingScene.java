package dev.totem.lumen.integration;

import dev.totem.lumen.profile.raster.RasterMaterialCapture;
import dev.totem.lumen.profile.raster.RasterLightingRenderer;
import dev.totem.lumen.profile.lumia.LumiaScene;
import dev.totem.lumen.profile.lumia.LumiaGlassMaterials;
import dev.totem.lumen.integration.LumiaPanelMasks;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.material.MaterialFlags;
import dev.totem.lumen.render.LumiaVoxelShape;
import dev.totem.lumen.render.RasterLightingVolume;
import dev.totem.lumen.render.RasterLightingWindow;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.Arrays;
import java.util.HashMap;
import net.minecraft.world.level.block.state.BlockState;

/** Bounded rolling window, urgent edits plus fair refresh. No world reads during GPU recording. */
public final class RasterLightingScene {
    // Section copies its inputs. The extractor only mutates this buffer on the client thread.
    private static final int[] sectionPixels = new int[4096];
    private static final RasterLightingVolume.Section UNKNOWN = new RasterLightingVolume.Section(sectionPixels);
    private static final RasterLightingVolume.Section AIR;
    static {
        Arrays.fill(sectionPixels, RasterLightingVolume.AIR);
        AIR = new RasterLightingVolume.Section(sectionPixels);
    }
    public static final LumiaPanelMasks panelMasks = new LumiaPanelMasks();
    private static ClientLevel level;
    private static RasterLightingWindow window;
    private static long epoch, extracted;
    private static volatile RasterLightingVolume snapshot;
    private static volatile boolean refreshRequested;

    private RasterLightingScene() { }
    public static boolean active() {
        return RendererSettings.lumiaEnabled() || RendererSettings.rasterLightingEnabled();
    }

    public static RasterLightingVolume snapshot() { return snapshot; }
    public static void requestRefresh() { refreshRequested = true; }

    public static void clear() {
        if (level != null) TotemLumenClient.LOGGER.info("Local lighting scene stopped: extractedSections={}", extracted);
        level = null; window = null; snapshot = null; extracted = 0;
    }

    public static void onBlockChanged(ClientLevel changedLevel, net.minecraft.core.BlockPos pos) {
        if (!active() || level != changedLevel || window == null) return;
        window.markEdited(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    /** On unload, discard stale occluders immediately; reload is captured under the normal budget. */
    public static void onChunkChanged(ClientLevel changedLevel, int sx, int sz) {
        if (!active() || level != changedLevel || window == null) return;
        for (int sy = 0; sy < RasterLightingVolume.SECTIONS; sy++)
            window.invalidate(sx, window.sectionY(sy * RasterLightingVolume.SECTIONS * RasterLightingVolume.SECTIONS), sz);
        snapshot = window.snapshot();
    }

    public static void tick(Minecraft client) {
        boolean unavailable = RendererSettings.lumiaEnabled() ? LumiaScene.failed() : RasterLightingRenderer.unavailable();
        if (!active() || unavailable || client.level == null || client.player == null) {
            if (level != null) clear();
            return;
        }
        // Camera entity can be detached from the player (spectator). No mutable reference escapes.
        var camera = client.getCameraEntity();
        if (camera == null) return;
        boolean modelsChanged = RendererSettings.lumiaEnabled()
                && panelMasks.observeModels(client.getModelManager().getBlockStateModelSet());
        if (refreshRequested || modelsChanged) {
            refreshRequested = false;
            clear();
        }
        int nx = RasterLightingVolume.origin(camera.getX());
        int ny = RasterLightingVolume.origin(camera.getY());
        int nz = RasterLightingVolume.origin(camera.getZ());
        if (level != client.level || window == null || !window.at(nx, ny, nz)) {
            window = new RasterLightingWindow(nx, ny, nz, ++epoch, level == client.level ? window : null);
            level = client.level;
            snapshot = window.snapshot(); // Rebase only same-world overlapping immutable data.
            TotemLumenClient.LOGGER.info("Local lighting window moved: retainedSections={}, capacity={}",
                    window.retainedSections(), RasterLightingVolume.SLOTS);
        }
        // 相機附近的視窗分批擷取，每個 tick 同時限制區段數與耗時，讓重建工作能隨著玩家移動逐步追上。
        long started = System.nanoTime();
        for (int n = 0; n < RasterLightingWindow.SECTIONS_PER_TICK; n++) {
            int slot = window.next();
            window.put(slot, captureSection(slot));
            extracted++;
            if (System.nanoTime() - started >= 2_000_000L) break;
        }
        snapshot = window.snapshot();
        if (extracted == 2 || extracted % 1200 == 0) {
            TotemLumenClient.LOGGER.info("Local lighting extraction: sectionsPerTick=2, total={}, cpuMs={}",
                    extracted, (System.nanoTime() - started) / 1_000_000.0);
        }
    }

    private static RasterLightingVolume.Section captureSection(int slot) {
        var chunk = level.getChunkSource().getChunk(window.sectionX(slot), window.sectionZ(slot), ChunkStatus.FULL, false);
        // 未載入的 chunk 仍可能有牆；已載入且全空的 section 才能確定是空氣。這兩種結果在遮擋與更新時要能區分。
        if (chunk == null) return UNKNOWN;
        int sectionIndex = chunk.getSectionIndexFromSectionY(window.sectionY(slot));
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) return AIR;
        var section = chunk.getSections()[sectionIndex];
        if (section.hasOnlyAir()) return AIR;
        int[] pixels = sectionPixels;
        int[] shapes = null;
        boolean lumia = RendererSettings.lumiaEnabled();
        var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        HashMap<BlockState, Long> resolved = new HashMap<>();
        for (int ly = 0; ly < 16; ly++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            BlockState state = section.getBlockState(lx, ly, lz);
            long cell = resolved.computeIfAbsent(state, RasterLightingScene::pack);
            int packed = (int) cell;
            int shape = (int) (cell >>> 32);
            int index = RasterLightingVolume.index(lx, ly, lz);
            int tag = packed >>> 24;
            if (lumia && (tag == 255 || tag == RasterLightingVolume.LUMIA_LOWERED_TAG_BASE || shape != 0)) {
                pos.set(window.sectionX(slot) * 16 + lx, window.sectionY(slot) * 16 + ly, window.sectionZ(slot) * 16 + lz);
                int mapColor = state.getMapColor(level, pos).id;
                if (shape != 0) {
                    if (shapes == null) shapes = new int[4096];
                    shapes[index] = (mapColor << 8) | shape;
                } else {
                    int base = tag == RasterLightingVolume.LUMIA_LOWERED_TAG_BASE ? tag : 192;
                    packed = (packed & 0xffffff) | ((base + mapColor) << 24);
                }
            }
            pixels[index] = packed;
        }
        var previous = window.section(slot);
        if (previous != null && previous.matches(pixels, shapes)) return previous;
        boolean collectEmitters = RendererSettings.lumiaEnabled() || RasterMaterialCapture.lightingPreviewRequested();
        return new RasterLightingVolume.Section(pixels, collectEmitters, shapes);
    }

    /** Low word is the primary ABGR texel, high word is the optional shape code. */
    private static long pack(BlockState state) {
        if (state.isAir()) return Integer.toUnsignedLong(RasterLightingVolume.AIR);
        var material = MinecraftMaterialResolver.resolve(state);
        boolean solid = state.canOcclude() && !MaterialFlags.has(material.flags(), MaterialFlags.TRANSLUCENT);
        // Reuse the RGB profile's source rules (including gameplay-strength override and
        // visual +1 adjustment). This helper is stateless; it does not run RGB propagation.
        int packed = RasterLightingVolume.packRgbSource(solid, ClientRgbVisualLightSource.packedFor(state));
        if (!RendererSettings.lumiaEnabled()) return Integer.toUnsignedLong(packed);
        if (LumiaVoxelShape.hasLoweredTop(state)) {
            return ((long) RasterLightingVolume.LUMIA_LOWERED_TAG_BASE << 24) | (packed & 0xffffff);
        }
        int shape = LumiaVoxelShape.code(state, RendererSettings.detailedBlockShapes());
        if (shape == 0) return Integer.toUnsignedLong(LumiaGlassMaterials.voxel(state, packed));
        if (shape >= 221 && shape <= 226) shape |= panelMasks.id(state, shape) << 16;
        return ((long) shape << 32) | ((long) RasterLightingVolume.LUMIA_SHAPED_TAG << 24) | (packed & 0xffffff);
    }
}
