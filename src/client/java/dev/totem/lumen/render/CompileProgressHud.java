package dev.totem.lumen.render;

import dev.totem.lumen.integration.CachedPipelinePreparation.Progress;
import dev.totem.lumen.profile.lumia.LumiaPreparation;
import dev.totem.lumen.profile.raster.RasterLightingRenderer;
import dev.totem.lumen.vulkan.P12FullBasePipeline;
import dev.totem.lumen.vulkan.P16MultipassReflection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Shows actual background work even when the player's preferred profile is waiting for it. */
public final class CompileProgressHud {
    private static final Identifier TRACK = Identifier.withDefaultNamespace("hud/experience_bar_background");
    private static final Identifier FILL = Identifier.withDefaultNamespace("hud/experience_bar_progress");
    private static final String PREFIX = "screen.totem-lumen.compile_hud";
    private static final int WIDTH = 182;
    private static final int ROW_HEIGHT = 21;

    private CompileProgressHud() {}

    public static int draw(GuiGraphicsExtractor graphics) {
        if (!RendererSettings.betaRendering()) return 0;
        int offset = batch(graphics, 0, ".lumia", LumiaPreparation.progress());
        offset = batch(graphics, offset, ".lumia_actors", LumiaPreparation.actorProgress());
        offset = batch(graphics, offset, ".raster", RasterLightingRenderer.preparationProgress());
        if (RendererBootstrap.preparationStatus() != ProfilePreparation.Status.PREPARING) return offset;
        String stage;
        int percent;
        switch (RendererBootstrap.state()) {
            case WAITING_FOR_DEVICE, WAITING_FOR_VULKAN_INTEROP -> {
                stage = ".backend";
                percent = 5;
            }
            case WAITING_FOR_PIPELINE -> {
                stage = ".bootstrap";
                percent = 20;
            }
            case READY_FOR_SCENE_EXTRACTION -> {
                if (P12FullBasePipeline.prewarmStage() != P12FullBasePipeline.PrewarmStage.READY) {
                    stage = ".full";
                    percent = 30;
                } else if (P16MultipassReflection.preparationStatus() != ProfilePreparation.Status.READY) {
                    stage = ".advanced";
                    percent = 85;
                } else {
                    stage = ".presentation";
                    percent = 95;
                }
            }
            default -> { return offset; }
        }
        Component label = Component.translatable(PREFIX, Component.translatable(PREFIX + stage), percent);
        return row(graphics, offset, label, WIDTH * percent / 100);
    }

    private static int batch(GuiGraphicsExtractor graphics, int offset, String stage, Progress progress) {
        if (progress == null) return offset;
        Component label = Component.translatable(PREFIX + stage, progress.completed(), progress.total());
        return row(graphics, offset, label, WIDTH * progress.completed() / progress.total());
    }

    private static int row(GuiGraphicsExtractor graphics, int offset, Component label, int filled) {
        int x = 8, y = 6 + offset;
        var font = Minecraft.getInstance().font;
        graphics.fill(x - 4, y - 2, x + Math.max(WIDTH, font.width(label)) + 4, y + 17, 0xa0000000);
        graphics.text(font, label, x, y, 0xffffffff, true);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TRACK, x, y + 10, WIDTH, 5);
        if (filled > 0) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FILL, WIDTH, 5, 0, 0, x, y + 10, filled, 5);
        }
        return offset + ROW_HEIGHT;
    }
}
