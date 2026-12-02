package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.pipeline.PipelineCache;
import dev.totem.lumen.mixin.LumiaPipelineCacheAccessor;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** A pack can change the meaning of UV2 or sample the background outside the glass branch. */
public final class LumiaGlassShaders {
    private static final Pattern INCLUDE = Pattern.compile("(?m)^\\h*#include\\h+<([^>]+)>");
    private static volatile WeakReference<ShaderManager.Configs> verified = new WeakReference<>(null);
    private static boolean active;

    private LumiaGlassShaders() {}

    public static void verify(ResourceProvider resources, ShaderManager.Configs configs) {
        if (matchesTerrain(resources)) verified = new WeakReference<>(configs);
    }

    static boolean matchesTerrain(ResourceProvider resources) {
        var checked = new HashSet<Identifier>();
        String terrain = "shaders/core/lumia_terrain.";
        try {
            return matches(resources, Identifier.fromNamespaceAndPath("totem-lumen", terrain + "vsh"), checked)
                    && matches(resources, Identifier.fromNamespaceAndPath("totem-lumen", terrain + "fsh"), checked);
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean matches(ResourceProvider resources, Identifier path, Set<Identifier> checked) throws IOException {
        if (!checked.add(path)) return true;
        var selected = resources.getResource(path);
        if (selected.isEmpty()) return false;
        String bundled = "/assets/" + path.getNamespace() + "/" + path.getPath();
        try (var stream = LumiaGlassShaders.class.getResourceAsStream(bundled)) {
            if (stream == null) return false;
            String expected = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            if (!expected.equals(selected.get().readAllAsString())) return false;
            var includes = INCLUDE.matcher(expected);
            while (includes.find()) {
                var id = Identifier.parse(includes.group(1)).withPrefix("shaders/include/");
                if (!matches(resources, id, checked)) return false;
            }
            return true;
        }
    }

    public static void replaceCache(PipelineCache next) {
        var source = verified.get();
        active = source != null && next != null && ((LumiaPipelineCacheAccessor) next).totemLumen$shaderSource() == source;
    }

    public static boolean active() { return active; }
}
