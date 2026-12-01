package dev.totem.lumen.integration;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.Minecraft;

/** Render-thread lifecycle for the optional RGB terrain path. */
public final class RgbGpuLighting {
    private static volatile boolean active;
    private static volatile boolean unsupportedPipeline;
    private static boolean loggedDraw;

    private RgbGpuLighting() {}

    public static boolean active() {
        return active;
    }

    /** Record the first actual terrain draw using the GPU path, not just pipeline readiness. */
    public static void recordDraw() {
        if (!loggedDraw) {
            loggedDraw = true;
            dev.totem.lumen.TotemLumenClient.LOGGER.info("RGB GPU RGBA terrain draw submitted");
        }
    }

    public static void rejectUnsupportedPipeline() {
        if (!unsupportedPipeline) {
            unsupportedPipeline = true;
            dev.totem.lumen.TotemLumenClient.LOGGER.warn(
                    "RGB GPU terrain encountered an unavailable pipeline; reverting to CPU terrain");
        }
    }

    public static void tick(Minecraft client) {
        if (!RenderSystem.isOnRenderThread()) return;
        boolean requested = RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB
                && RendererSettings.rgbGpuLightingEnabled();
        if (!requested) unsupportedPipeline = false;
        RgbGpuTerrainPipelines.tick(requested);
        RgbGpuLightAtlas.reapRetired();
        boolean available = requested && !unsupportedPipeline && client.level != null
                && RgbGpuTerrainPipelines.readyForStandardTerrain();
        if (available) {
            available = RgbGpuLightAtlas.prepare(client.level.dimension().identifier().toString());
        }
        if (active != available) {
            active = available;
            loggedDraw = false;
            dev.totem.lumen.TotemLumenClient.LOGGER.info(
                    "RGB terrain lighting path active: {}", available ? "GPU RGBA" : "CPU");
            // Rebuild native terrain meshes so their baked vertex colors match the selected path.
            if (client.level != null) client.levelExtractor.allChanged();
        }
        if (!requested || client.level == null) RgbGpuLightAtlas.close();
    }

    public static void close() {
        active = false;
        RgbGpuLightAtlas.shutdown();
        RgbGpuTerrainPipelines.invalidate();
    }
}
