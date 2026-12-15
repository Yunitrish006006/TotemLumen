package dev.totem.lumen.mixin;

import dev.totem.lumen.integration.IndigoRgbContext;

import com.mojang.blaze3d.vertex.QuadInstance;
import dev.totem.lumen.profile.lumia.LumiaTerrainMaterials;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import dev.totem.lumen.render.RendererSettings;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 26.4 terrain overrides the base transform and retains model-local quad positions. */
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainAltModelBlockRendererImpl", remap = false)
public abstract class VanillaRgbIndigoTerrainMixin {
    @Shadow @Final private QuadInstance quadInstance;
    @Inject(method = "transform", at = @At("RETURN"), require = 1)
    private void totemLumen$applyTerrainLighting(MutableQuadView quad, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        var context = (IndigoRgbContext) this;
        boolean lumia = RendererSettings.lumiaEnabled();
        totemLumen$adjustBrightness(quadInstance, lumia);
        if (lumia) LumiaTerrainMaterials.tagTerrain(quad, context.totemLumen$state());
        Direction face = quad.cullFace() != null ? quad.cullFace() : quad.nominalFace();
        VanillaRgbLighting.applySurfaceTint(quad, context.totemLumen$level(),
                context.totemLumen$state(), context.totemLumen$pos(), face);
    }

    @Unique
    private static void totemLumen$adjustBrightness(QuadInstance instance, boolean lumia) {
        // Indigo stores native directional/AO shading separately from quad colors in 26.4.
        // Lumia computes that lighting itself and expects neutral brightness on terrain.
        if (lumia) instance.setBrightness((short) 255);
    }

}
