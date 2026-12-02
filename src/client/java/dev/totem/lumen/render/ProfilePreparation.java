package dev.totem.lumen.render;

import dev.totem.lumen.profile.lumia.LumiaPreparation;
import dev.totem.lumen.profile.raster.RasterLightingRenderer;
import dev.totem.lumen.render.RendererSettings.RenderProfile;

/** Shader readiness is independent of active-world resources and the saved profile preference. */
public final class ProfilePreparation {
    public enum Status { IDLE, PREPARING, READY, FAILED }

    private ProfilePreparation() {}

    // 視訊選單和模式切換共用這個查詢；各模式各自回報準備進度，玩家可先使用已就緒的模式。
    public static Status status(RenderProfile profile) {
        return switch (profile) {
            case MINECRAFT_PURE, MINECRAFT_RGB -> Status.READY;
            case TOTEM_LUMEN -> RendererBootstrap.preparationStatus();
            case RASTER_RAY -> RasterLightingRenderer.preparationStatus();
            case LUMIA -> LumiaPreparation.status();
        };
    }

    public static boolean ready(RenderProfile profile) {
        return status(profile) == Status.READY;
    }
}
