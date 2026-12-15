package dev.totem.lumen.mixin;

import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaGlassShaders;
import dev.totem.lumen.profile.lumia.LumiaScene;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Retains glass demand on the common batch for both terrain draw paths. */
@Mixin(ChunkSectionsToRender.class)
abstract class LumiaTerrainMixin implements LumiaGlassDemand.Batch {
    @Unique private boolean totemLumen$glassFree;

    @Override public boolean totemLumen$glassFree() {
        return LumiaGlassShaders.active() && (totemLumen$glassFree || LumiaScene.glassBackgroundDisabled());
    }

    @Override public void totemLumen$setGlassFree(boolean value) { totemLumen$glassFree = value; }
}
