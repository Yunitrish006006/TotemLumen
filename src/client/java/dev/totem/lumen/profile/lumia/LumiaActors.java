package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import dev.totem.lumen.render.RendererSettings;
import java.util.Map;
import net.minecraft.resources.Identifier;

/** Selects compatible world-space feature pipelines, including their native OIT accumulation variants. */
public final class LumiaActors {
    public static final int EMISSION_FLAG = 256;
    private static final Map<Identifier, Identifier> SHADERS = Map.of(
            vanilla("entity"), lumia("entity"),
            vanilla("item"), lumia("item"),
            vanilla("block"), lumia("block"),
            vanilla("particle"), lumia("particle"),
            vanilla("text"), lumia("text"),
            vanilla("clouds"), lumia("clouds"),
            vanilla("rendertype_leash"), lumia("leash"));
    private static boolean worldDraw;

    private LumiaActors() {}

    private static Identifier vanilla(String name) {
        return Identifier.fromNamespaceAndPath("minecraft", "core/" + name);
    }

    private static Identifier lumia(String name) {
        return Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_" + name);
    }

    public static boolean setWorldDraw(boolean enabled) {
        boolean previous = worldDraw;
        worldDraw = enabled;
        return previous;
    }

    public static boolean active() {
        return worldDraw && LumiaScene.ready();
    }

    public static boolean suppressVanillaShadow() {
        return worldDraw && RendererSettings.lumiaEnabled();
    }

    public static RenderPipeline variant(RenderPipeline source, RenderPassLayout.Subpass subpass) {
        return variant(source, subpass, LumiaPipelines.currentQualityFlags());
    }

    static RenderPipeline variant(RenderPipeline source, RenderPassLayout.Subpass subpass, int quality) {
        var candidate = variant(source, quality);
        return candidate != source && LumiaPreparation.installed(candidate, subpass) ? candidate : source;
    }

    static RenderPipeline variant(RenderPipeline source, int quality) {
        var shader = source.getShaders().get(ShaderType.VERTEX);
        var replacement = SHADERS.get(shader);
        var flags = source.getShaderDefines().flags();
        if (replacement == null || !shader.equals(source.getShaders().get(ShaderType.FRAGMENT))
                || flags.contains("IS_GUI") || flags.contains("IS_SEE_THROUGH")
                || flags.contains("EMISSIVE") || flags.contains("OIT_ALPHA_ONLY")) return source;
        // In 26.4 GUI and see-through text use the same shader as world text, but omit both
        // fog and the UV2 lightmap vertex input. The native define identifies lit world text.
        if (shader.equals(vanilla("text")) && (!flags.contains("AFFECTED_BY_FOG_AND_LIGHT")
                || source.getBindGroupLayouts().stream().flatMap(layout -> layout.uniforms().stream())
                .noneMatch(uniform -> uniform.name().equals("Fog") && uniform.type() == UniformType.UNIFORM_BUFFER))) {
            return source;
        }
        return LumiaPipelines.variant(source, replacement, false, quality);
    }
}
